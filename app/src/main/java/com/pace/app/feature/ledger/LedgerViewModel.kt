package com.pace.app.feature.ledger

import android.database.sqlite.SQLiteException
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pace.app.core.model.ModelFailure
import com.pace.app.core.model.ModelSettingsStore
import com.pace.app.core.time.DeviceCalendar
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine

internal class LedgerViewModel(
    private val database: LedgerDatabase,
    val calendar: DeviceCalendar,
    private val models: ModelSettingsStore,
) : ViewModel() {
    private val dao = database.ledger()
    val settings = models.settings
    var ledger by mutableStateOf<Ledger?>(null)
        private set
    var turns by mutableStateOf<List<Turn>>(emptyList())
        private set
    var session by mutableStateOf("")
        private set
    private val drafts = mutableStateMapOf<String, String>()
    var draft: String
        get() = drafts[session].orEmpty()
        set(value) {
            drafts[session] = value
            chatError = null
        }
    var pending by mutableStateOf<String?>(null)
        private set
    var chatError by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    init {
        connect()
    }

    fun connect() {
        viewModelScope.launch {
            error = null
            try {
                combine(database.observe(), dao.conversations(), ::Pair).collect { (current, history) ->
                    ledger = current
                    turns = history
                    if (session.isEmpty()) session = history.lastOrNull()?.session ?: newId()
                }
            } catch (_: SQLiteException) {
                ledger = null
                error = "账本读取失败，请重试"
            }
        }
    }

    fun select(id: String) {
        session = id
        chatError = null
    }

    fun send() {
        val text = draft.trim()
        if (text.isEmpty() || pending != null) return
        pending = text
        chatError = null
        val id = session
        val history = turns
        viewModelScope.launch {
            try {
                val credentials = models.credentials() ?: throw ModelFailure("请先配置模型服务")
                val base = dao.read()
                val result = withContext(Dispatchers.IO) {
                    respond(base, calendar.now(), id, history, text, credentials)
                }
                dao.commit(base, result.next, result.turn)
                drafts.remove(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val reason = when (failure) {
                    is SQLiteException -> "本机保存失败"
                    is ModelFailure, is IllegalArgumentException -> failure.message
                    else -> "模型未能完成请求"
                }
                chatError = "$reason。本次未写入，可重试或手动记账。"
            } finally {
                pending = null
            }
        }
    }

    private fun write(done: () -> Unit, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                block()
                done()
            } catch (failure: IllegalArgumentException) {
                error = failure.message
            } catch (_: SQLiteException) {
                error = "本机写入失败，请重试"
            } finally {
                busy = false
            }
        }
    }

    fun edit(base: Ledger, done: () -> Unit, change: Ledger.() -> Ledger) =
        write(done) { dao.commit(base, base.change()) }

    fun correct(amount: Long, done: () -> Unit) = write(done) {
        dao.calibrate(Calibration(amount, calendar.now().toOffsetDateTime().toString()))
    }

    fun undo(id: Long) = write({}) { dao.undo(id) }

    suspend fun draw(name: String) = models.credentials()?.let { drawIcon(name, it) }
}
