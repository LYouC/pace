package com.pace.app.feature.diary

import com.pace.app.core.model.KoogModelTransport
import com.pace.app.core.model.ModelCredentials
import com.pace.app.core.model.ModelSettings
import java.net.InetAddress
import java.net.Proxy
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test

class GreetingTest {
    @Test fun cacheOnlyChangesTheMatchingDay() {
        val day = LocalDate.of(2026, 12, 31)
        val cached = Greeting(day, "窗边有阳光。")
        assertEquals(cached.line, day.greeting(cached))
        val next = day.plusDays(1)
        assertEquals(next.greeting(null), next.greeting(cached))
        assertNotEquals(day.greeting(null), next.greeting(null))
    }

    @Test fun sendsOnlyAFixedRequestAndRejectsMultilineOutput() = runBlocking {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
        val tls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .sslSocketFactory(tls.sslSocketFactory(), tls.trustManager).build()
        MockWebServer().use { server ->
            server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory())
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val url = server.url("/v1").newBuilder().host("127.0.0.1").build().toString()
            val credentials = ModelCredentials(ModelSettings(url, "sample", true), "fake-key")
            suspend fun ask(line: String): String? {
                val chunk = """{"id":"sample","created":1760000000,"model":"sample","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"content":${JsonPrimitive(line)}},"finish_reason":"stop"}]}"""
                server.enqueue(MockResponse.Builder().setHeader("Content-Type", "text/event-stream")
                    .body("data: $chunk\n\ndata: [DONE]\n\n").build())
                return generateGreeting(credentials, KoogModelTransport(client))
            }
            assertEquals("一片晴空。", ask("一片晴空。"))
            val body = Json.parseToJsonElement(requireNotNull(server.takeRequest().body).utf8()).jsonObject
            val message = body.getValue("messages").jsonArray.single().jsonObject
            assertEquals(GreetingRequest, message.getValue("content").jsonPrimitive.content)
            assertTrue(body["tools"]?.jsonArray.orEmpty().isEmpty())
            assertNull(ask("一段\n另一段"))
        }
    }
}
