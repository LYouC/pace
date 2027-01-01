package com.pace.app.shell.update

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GitHubUpdatesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun release(version: String) =
        """{"tag_name":"v$version","assets":[{"name":"pace.apk","size":4}],"extra":"ignored"}"""

    private fun updates(block: (Interceptor.Chain) -> Response) =
        GitHubUpdates(OkHttpClient.Builder().addInterceptor(block).build())

    private fun Interceptor.Chain.reply(body: String, code: Int = 200) = Response.Builder()
        .request(request()).protocol(Protocol.HTTP_1_1).code(code).message("test")
        .body(body.toResponseBody()).build()

    @Test
    fun comparesNumericVersionsAndIgnoresOlderReleases() {
        val current = "0.9.9"
        assertNull(parseUpdate(release(current), current))
        assertNull(parseUpdate(release("0.8.20"), current))
        for (next in listOf("0.9.10", "0.10.0", "1.0.0")) {
            assertEquals(UpdateRelease(next, 4), parseUpdate(release(next), current))
        }
    }

    @Test
    fun invalidReleaseCannotReportCurrentOrOfferBrokenUpdate() {
        for (invalid in listOf("not JSON", "{}", release("next"), release("1.2.3-rc"),
            release("2.0.0").replace("pace.apk", "other.apk"))) {
            assertThrows(IOException::class.java) { parseUpdate(invalid, "1.0.0") }
        }
    }

    @Test
    fun checksLatestThenDownloadsOnlyThatTag() = runBlocking {
        val requests = mutableListOf<String>()
        val source = updates { chain ->
            requests += chain.request().url.toString()
            chain.reply(if (requests.size == 1) release("99.0.0") else "pace")
        }
        val newer = requireNotNull(source.check())
        val file = folder.newFile()
        val progress = mutableListOf<Int>()
        source.download(newer, file) { progress += it }
        assertEquals("pace", file.readText())
        assertEquals(100, progress.last())
        assertEquals(listOf(
            "https://api.github.com/repos/LYouC/pace/releases/latest",
            "https://github.com/LYouC/pace/releases/download/v99.0.0/pace.apk",
        ), requests)
    }

    @Test
    fun rejectsShortOrOversizedDownloads() {
        for (body in listOf("abc", "abcde")) {
            assertThrows(IOException::class.java) {
                runBlocking { updates { it.reply(body) }.download(UpdateRelease("1.0.0", 4), folder.newFile()) {} }
            }
        }
    }

    @Test
    fun connectivityErrorsAreDistinctFromBadApiResponses() {
        for (error in listOf(UnknownHostException(), SocketTimeoutException())) {
            assertThrows(GitHubUnavailable::class.java) { runBlocking { updates { throw error }.check() } }
        }
        assertThrows(GitHubUnavailable::class.java) { runBlocking { updates { it.reply("", 502) }.check() } }
        val invalid = assertThrows(IOException::class.java) { runBlocking { updates { it.reply("", 404) }.check() } }
        assertFalse(invalid is GitHubUnavailable)
    }
}
