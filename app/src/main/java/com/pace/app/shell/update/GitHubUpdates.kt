package com.pace.app.shell.update

import com.pace.app.BuildConfig
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody

internal data class UpdateRelease(val version: String, val size: Long)

@Serializable
private data class Release(val tag_name: String, val assets: List<Asset>)

@Serializable
private data class Asset(val name: String, val size: Long)

private val json = Json { ignoreUnknownKeys = true }
private const val repo = "LYouC/pace"

private fun versionParts(version: String): List<Int> {
    if (!version.matches(Regex("""\d+\.\d+\.\d+"""))) throw IOException()
    return version.split('.').map { it.toIntOrNull() ?: throw IOException() }
}

internal fun parseUpdate(body: String, current: String): UpdateRelease? {
    val release = try {
        json.decodeFromString<Release>(body)
    } catch (e: SerializationException) {
        throw IOException(e)
    }
    if (!release.tag_name.startsWith("v")) throw IOException()
    val version = release.tag_name.drop(1)
    val latest = versionParts(version)
    val installed = versionParts(current)
    val difference = latest.indices.firstOrNull { latest[it] != installed[it] } ?: return null
    if (latest[difference] < installed[difference]) return null
    val apk = release.assets.singleOrNull { it.name == "pace.apk" && it.size > 0 } ?: throw IOException()
    return UpdateRelease(version, apk.size)
}

internal class GitHubUnavailable(cause: IOException? = null) : IOException(cause)

internal class GitHubUpdates(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followSslRedirects(false)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    suspend fun check(): UpdateRelease? = get("https://api.github.com/repos/$repo/releases/latest", 15) {
        parseUpdate(it.string(), BuildConfig.VERSION_NAME)
    }

    suspend fun download(release: UpdateRelease, target: File, progress: (Int) -> Unit) {
        get("https://github.com/$repo/releases/download/v${release.version}/pace.apk", 0) { body ->
            val input = body.byteStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            target.outputStream().buffered().use { output ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > release.size) throw IOException()
                    output.write(buffer, 0, count)
                    progress((total * 100 / release.size).toInt())
                }
            }
            if (total != release.size) throw IOException()
        }
    }

    private suspend fun <T> get(url: String, timeoutSeconds: Long, consume: (ResponseBody) -> T): T =
        withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { continuation ->
                val call = client.newCall(Request.Builder().url(url).header("User-Agent", "pace-android").build())
                call.timeout().timeout(timeoutSeconds, TimeUnit.SECONDS)
                continuation.invokeOnCancellation { call.cancel() }
                try {
                    val result = call.execute().use { response ->
                        if (response.code in 502..504) throw GitHubUnavailable()
                        if (response.code != 200) throw IOException()
                        consume(response.body)
                    }
                    continuation.resumeWith(Result.success(result))
                } catch (e: IOException) {
                    val error = when (e) {
                        is UnknownHostException, is SocketException, is InterruptedIOException, is SSLException ->
                            GitHubUnavailable(e)
                        else -> e
                    }
                    continuation.resumeWithException(error)
                }
            }
        }
}
