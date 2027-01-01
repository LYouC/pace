package com.pace.app.feature.diary

import android.database.sqlite.SQLiteException
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pace.app.core.model.ModelSettingsStore
import com.pace.app.core.time.DeviceCalendar
import java.time.LocalDate
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class DiaryIndex(
    val entries: List<DiarySummary>,
    val drafts: List<DraftKey>,
    val greeting: Greeting?,
) {
    val days = entries.groupBy { it.day }
}

internal sealed class DiaryPage(val depth: Int) {
    data object Home : DiaryPage(0)
    data object Month : DiaryPage(1)
    data object Year : DiaryPage(2)
    class Read(val entry: DiaryEntry) : DiaryPage(2)
    class Write(val original: DiaryEntry?, initial: DiaryEntry) : DiaryPage(3) {
        val key = DraftKey(initial.day, initial.id)
        var value by mutableStateOf(initial)
        val changed get() = if (original == null) !value.empty else value != original
    }
}

internal class DiaryViewModel(
    private val dao: DiaryDao,
    val calendar: DeviceCalendar,
    private val settings: ModelSettingsStore,
) : ViewModel() {
    val index = combine(dao.summaries(), dao.drafts(), dao.greeting(), ::DiaryIndex)
    private val failedDrafts = mutableStateMapOf<DraftKey, DiaryPage.Write>()
    val recovery get() = failedDrafts.keys
    var page by mutableStateOf<DiaryPage>(DiaryPage.Home)
        private set
    var selected by mutableStateOf<LocalDate?>(null)
        private set
    var year by mutableIntStateOf(calendar.today().year)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var greetingError by mutableStateOf<String?>(null)
        private set

    private val storage = Mutex()
    private var session = 0
    private var pending: Job? = null
    private var request: Job? = null
    private val listPage get() = if (selected == null) DiaryPage.Home else DiaryPage.Month

    fun home() {
        selected = null
        navigate(DiaryPage.Home)
    }

    fun month(day: LocalDate) {
        selected = day
        navigate(DiaryPage.Month)
    }

    fun year(value: Int) {
        year = value
        navigate(DiaryPage.Year)
    }

    fun toList() = navigate(listPage)

    private fun navigate(target: DiaryPage) {
        error = null
        page = target
    }

    fun read(id: Long) = access("未能打开，请重试", listPage) {
        dao.read(id)?.let(DiaryPage::Read) ?: listPage
    }

    fun write(day: LocalDate, id: Long = 0L, source: DiaryPage = listPage) = access("未能打开，请重试", source) {
        failedDrafts[DraftKey(day, id)]?.let { return@access DiaryPage.Write(it.original, it.value) }
        val original = if (id == 0L) null else dao.read(id) ?: return@access listPage
        val entry = dao.draft(day, id)?.entry() ?: original ?: DiaryEntry(day = day, time = calendar.now().toLocalTime())
        DiaryPage.Write(original, entry)
    }

    fun change(editor: DiaryPage.Write, value: DiaryEntry) {
        if (page !== editor || busy) return
        editor.value = value
        error = null
        pending?.cancel()
        pending = viewModelScope.launch {
            delay(250)
            stash(editor)
        }
    }

    private suspend fun stash(editor: DiaryPage.Write) {
        try {
            storage.withLock {
                val entry = editor.value
                if (editor.changed) dao.stash(entry) else dao.discard(entry.day, entry.id)
                failedDrafts.remove(editor.key)
            }
        } catch (_: SQLiteException) {
            failedDrafts[editor.key] = editor
            if (page === editor) error = "草稿暂存失败，请重试保存"
        }
    }

    fun save(editor: DiaryPage.Write) = access("保存失败，请点对勾重试", editor) {
        val entry = editor.value
        if (entry.body.isBlank()) {
            dao.stash(entry)
            editor.original?.let(DiaryPage::Read) ?: listPage
        } else {
            dao.save(entry)
            if (editor.original == null) listPage else DiaryPage.Read(entry.copy(title = entry.title.trim()))
        }
    }

    fun discard(editor: DiaryPage.Write) = access("未能放弃，请重试", editor) {
        dao.discard(editor.value.day, editor.value.id)
        editor.original?.let(DiaryPage::Read) ?: listPage
    }

    fun delete(reader: DiaryPage.Read) = access("删除失败，请重试", reader) {
        val entry = reader.entry
        dao.delete(entry)
        failedDrafts.remove(DraftKey(entry.day, entry.id))
        listPage
    }

    // Serialize draft writes and commits. A completed operation may not reopen a closed page.
    private fun access(message: String, source: DiaryPage, operation: suspend () -> DiaryPage) {
        if (busy || source !== page) return
        pending?.cancel()
        val started = session
        busy = true
        error = null
        viewModelScope.launch {
            try {
                val result = storage.withLock { operation() }
                if (source is DiaryPage.Write) failedDrafts.remove(source.key)
                if (started == session && page === source) navigate(result)
            } catch (_: SQLiteException) {
                if (source is DiaryPage.Write) stash(source)
                if (started == session && page === source) error = message
            } finally {
                busy = false
            }
        }
    }

    fun refresh(day: LocalDate) {
        if (refreshing) return
        refreshing = true
        greetingError = null
        request = viewModelScope.launch {
            try {
                val credentials = settings.credentials()
                if (credentials == null) {
                    greetingError = "尚未配置模型，仍可离线写作"
                    return@launch
                }
                val line = withContext(Dispatchers.IO) { generateGreeting(credentials) }
                if (line == null) greetingError = "没能换句，再试一次吧"
                else if (day == calendar.today()) dao.remember(Greeting(day, line))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                greetingError = "没能换句，再试一次吧"
            } finally {
                refreshing = false
            }
        }
    }

    fun leave() {
        session++
        pending?.cancel()
        val editor = page as? DiaryPage.Write
        if (editor != null && !busy) viewModelScope.launch { stash(editor) }
        request?.cancel()
        greetingError = null
        home()
    }
}
