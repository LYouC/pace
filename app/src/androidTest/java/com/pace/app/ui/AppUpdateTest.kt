package com.pace.app.ui

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.BuildConfig
import com.pace.app.GitHubUpdates
import com.pace.app.MainActivity
import com.pace.app.PaceApplication
import com.pace.app.UpdateRelease
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class AppUpdateTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext
    private val automation = instrumentation.uiAutomation
    private lateinit var activity: MainActivity
    private lateinit var model: AppUpdateViewModel

    private fun launch(saved: SavedStateHandle = SavedStateHandle(), block: (Interceptor.Chain) -> Response) {
        val source = GitHubUpdates(OkHttpClient.Builder().addInterceptor(block).build())
        activity = instrumentation.startActivitySync(
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        instrumentation.runOnMainSync {
            model = AppUpdateViewModel(activity.application, saved, source)
            activity.setContent { UpdateControl(model) }
        }
    }

    @After
    fun close() {
        instrumentation.runOnMainSync {
            if (::model.isInitialized) model.dismiss()
            if (::activity.isInitialized) activity.finish()
        }
    }

    private fun await(label: String, exact: Boolean = false): AccessibilityNodeInfo {
        fun AccessibilityNodeInfo.match(): AccessibilityNodeInfo? {
            if (isVisibleToUser && (if (exact) text?.toString() == label else text?.contains(label) == true)) return this
            return (0 until childCount).firstNotNullOfOrNull { getChild(it)?.match() }
        }
        val deadline = SystemClock.uptimeMillis() + 6000
        do {
            automation.clearCache()
            automation.rootInActiveWindow?.match()?.let { return it }
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < deadline)
        error("未显示 $label，当前状态 ${model.state.value}")
    }

    private fun click(label: String) {
        var node = await(label, exact = true)
        while (!node.isClickable) node = requireNotNull(node.parent)
        assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun Interceptor.Chain.release(version: String = "99.0.0") = Response.Builder()
        .request(request()).protocol(Protocol.HTTP_1_1).code(200).message("test")
        .body("""{"tag_name":"v$version","assets":[{"name":"pace.apk","size":4}]}""".toResponseBody())
        .build()

    @Test
    fun cancelledCheckCannotReplaceNextResult() {
        val started = CountDownLatch(1)
        val calls = AtomicInteger()
        launch { chain ->
            if (calls.incrementAndGet() == 1) {
                started.countDown()
                val deadline = SystemClock.uptimeMillis() + 6000
                while (!chain.call().isCanceled() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(20)
                throw SocketTimeoutException()
            }
            chain.release()
        }
        click("检查更新")
        assertTrue(started.await(3, TimeUnit.SECONDS))
        click("取消")
        click("检查更新")
        await("发现新版本 v99.0.0")
        assertEquals(2, calls.get())
    }

    @Test
    fun restoredPermissionWithEvictedApkOffersDirectDownload() {
        val saved = SavedStateHandle()
        val release = UpdateRelease("99.0.0", 4)
        instrumentation.runOnMainSync {
            AppUpdateViewModel(app as PaceApplication, saved).requirePermission(
                UpdateState.Ready(app.cacheDir.resolve("updates/missing.apk"), release),
            )
        }
        launch(saved) { throw UnknownHostException() }
        await("安装包已被清理")
        click("重试")
        await("可能无法访问 GitHub")
        assertEquals(release, (model.state.value as UpdateState.Failed).release)
    }

    @Test
    fun networkFailureCanRetryAndShowCurrent() {
        val calls = AtomicInteger()
        launch {
            if (calls.incrementAndGet() == 1) throw UnknownHostException()
            it.release(BuildConfig.VERSION_NAME)
        }
        await("v${BuildConfig.VERSION_NAME}")
        assertEquals(0, calls.get())
        click("检查更新")
        await("可能无法访问 GitHub")
        click("重试")
        await("当前已是最新版本")
        click("确定")
        assertEquals(UpdateState.Idle, model.state.value)
        assertEquals(2, calls.get())
    }

    @Test
    fun downloadRetrySkipsCheckAndCancelStopsCall() {
        val downloads = AtomicInteger()
        val checks = AtomicInteger()
        val cancelled = CountDownLatch(1)
        launch { chain ->
            if (chain.request().url.host == "api.github.com") {
                checks.incrementAndGet()
                return@launch chain.release()
            }
            if (downloads.incrementAndGet() == 1) throw SocketTimeoutException()
            val deadline = SystemClock.uptimeMillis() + 8000
            while (!chain.call().isCanceled() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(20)
            if (chain.call().isCanceled()) cancelled.countDown()
            throw SocketTimeoutException()
        }
        click("检查更新")
        await("发现新版本 v99.0.0")
        click("立即更新")
        await("可能无法访问 GitHub")
        click("重试")
        await("0%")
        click("取消下载")
        assertTrue(cancelled.await(3, TimeUnit.SECONDS))
        assertEquals(1, checks.get())
        assertEquals(2, downloads.get())
        assertEquals(UpdateState.Idle, model.state.value)
    }

    @Test
    fun invalidApkNeverStartsInstaller() {
        launch { chain ->
            if (chain.request().url.host == "api.github.com") chain.release()
            else chain.release().newBuilder().body("oops".toResponseBody()).build()
        }
        click("检查更新")
        click("立即更新")
        await("无法覆盖安装")
        click("取消")
    }
}
