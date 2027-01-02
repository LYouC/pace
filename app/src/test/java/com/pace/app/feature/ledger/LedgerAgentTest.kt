package com.pace.app.feature.ledger

import com.pace.app.core.model.KoogModelTransport
import com.pace.app.core.model.ModelCredentials
import com.pace.app.core.model.ModelSettings
import java.net.InetAddress
import java.net.Proxy
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test

class LedgerAgentTest {
    private val now = ZonedDateTime.parse("2027-02-02T15:32:10+08:00")
    private val book = Ledger()
    private val cab = Action("add", amount = "36", kind = "支出", title = "打车", category = "交通", date = "2027-02-01")
    private val meal = Action("add", amount = "28", kind = "支出", title = "午饭", category = "餐饮")

    @Test fun onlyVisibleRowsCanBeEditedAndInvalidBatchIsAtomic() {
        val tools = LedgerTools(book, now)
        assertTrue(runCatching { tools.change(Batch(listOf(cab, meal.copy(amount = null)))) }.isFailure)
        assertEquals(book, tools.book)
        tools.change(Batch(listOf(cab, meal)))
        val two = tools.book
        assertEquals(2, two.items.size)
        val row = two.items.values.single { it.title == "打车" }
        assertEquals(now.toLocalDate().minusDays(1), row.day)
        val edit = LedgerTools(two, now)
        val request = Batch(listOf(Action("edit", id = row.id, amount = "28", note = "回家")))
        assertTrue(runCatching { edit.change(request) }.isFailure)
        assertFalse(edit.lookup(Lookup("summary")).toString().contains(row.id))
        edit.lookup(Lookup("details", keyword = "打车"))
        edit.change(request)
        assertEquals(two.save(row.copy(amount = 2800, note = "回家")), edit.book)
        assertEquals(two, edit.book.restore(two.changesTo(edit.book)))
    }

    @Test fun createRenameAndRemoveTag() {
        val tools = LedgerTools(book, now)
        tools.change(Batch(listOf(meal.copy(tags = listOf("杭州")))))
        val one = tools.book
        val label = one.names(Kind.Tag).single()
        val rename = LedgerTools(one, now)
        rename.lookup(Lookup("catalog"))
        rename.change(Batch(listOf(Action("renameLabel", id = label.id, name = "出差"))))
        val remove = LedgerTools(rename.book, now)
        remove.lookup(Lookup("catalog"))
        remove.change(Batch(listOf(Action("removeLabel", id = label.id))))
        assertTrue(remove.book.items.values.single().tags.isEmpty())
        assertEquals(2800, remove.book.items.values.single().amount)
    }

    @Test fun drawingAcceptsOnlyBoundedPoints() {
        assertEquals(2, strokes("1,2 3,4;3,4 5,7")?.size)
        listOf("1,2 3,24", "1,2 3", "<svg></svg>", "1,1 2,2;".repeat(20)).forEach { assertNull(strokes(it)) }
    }

    @Test fun koogFollowsUpAndUsesOnlyThisSessionAndRequestedData() = runBlocking {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
        val tls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .sslSocketFactory(tls.sslSocketFactory(), tls.trustManager).build()
        val transport = KoogModelTransport(client)
        MockWebServer().use { server ->
            server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory())
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val url = server.url("/v1").newBuilder().host("127.0.0.1").build().toString()
            val credentials = ModelCredentials(ModelSettings(url, "sample", true), "fake-key")
            fun enqueue(delta: String, finish: String = "stop") {
                val frame = """{"id":"sample","created":1760000000,"model":"sample","object":"chat.completion.chunk","choices":[{"index":0,"delta":$delta,"finish_reason":"$finish"}]}"""
                server.enqueue(MockResponse.Builder().setHeader("Content-Type", "text/event-stream")
                    .body("data: $frame\n\ndata: [DONE]\n\n").build())
            }
            fun tool(name: String, args: String) = enqueue(
                """{"tool_calls":[{"index":0,"id":"call1","type":"function","function":{"name":"$name","arguments":${JsonPrimitive(args)}}}]}""",
                "tool_calls",
            )
            fun body() = requireNotNull(server.takeRequest().body).utf8()
            val hidden = Item(amount = 100, happened = "2027-01-02T10:00Z", category = defaults.first().id, note = "私人备注")
            val base = book.save(hidden)
            val previous = Turn(session = "one", question = "今天买了本书", answer = "花了多少？", sent = now.toString())
            tool("changeLedger", """{"actions":[{"type":"add","amount":"45","kind":"支出","category":"图书","title":"书"}]}""")
            enqueue("""{"content":"写入了两次"}""")
            val answer = withTimeout(20000) {
                respond(base, now, "one", listOf(previous, previous.copy(session = "two", question = "别的会话")),
                    "45", credentials, transport)
            }
            assertEquals(2, answer.next.items.size)
            assertTrue(answer.turn.answer.contains("已记支出"))
            assertTrue(answer.turn.answer.contains("45.00"))
            assertFalse(answer.turn.answer.contains("两次"))
            val first = body()
            assertTrue("买了本书" in first && "花了多少" in first && "changeLedger" in first && "actions" in first)
            assertFalse("别的会话" in first || "私人备注" in first || "fake-key" in first)
            assertTrue("staged" in body())
            tool("lookup", """{"mode":"summary","from":"2027-02-02","to":"2027-02-02"}""")
            enqueue("""{"content":"今天已记录 1 笔，共花费 45 元"}""")
            val query = respond(answer.next, now, "one", emptyList(), "今天花了多少？", credentials, transport)
            assertEquals(answer.next, query.next)
            assertEquals("今天已记录 1 笔，共花费 45 元", query.turn.answer)
            body()
            val summary = body()
            assertTrue("45.00" in summary && "私人备注" !in summary)
            enqueue("""{"content":"已记收入30元"}""")
            assertTrue(runCatching { respond(base, now, "one", emptyList(), "退款30", credentials, transport) }.isFailure)
            body()
            enqueue("""{"content":"已经帮你记好了"}""")
            assertTrue(runCatching { respond(base, now, "one", emptyList(), "退款30", credentials, transport) }.isFailure)
            body()
            val tag = Label(name = "短途", kind = Kind.Tag)
            val tagged = base.save(tag).save(hidden.copy(tags = setOf(tag.id)))
            tool("lookup", """{"mode":"catalog"}""")
            tool("changeLedger", """{"actions":[{"type":"removeLabel","id":"${tag.id}"}]}""")
            enqueue("""{"content":"已移除"}""")
            val removed = respond(tagged, now, "one", emptyList(), "删除短途标签", credentials, transport)
            assertEquals(base, removed.next)
            assertTrue("1 笔" in removed.turn.answer && "私人备注" !in removed.turn.answer)
            repeat(3) { assertFalse("私人备注" in body()) }
            enqueue("""{"content":"3,10 12,2 20,10"}""")
            assertNotNull(drawIcon("房子", credentials, transport))
            val icon = body()
            assertTrue("房子" in icon && "私人备注" !in icon && "changeLedger" !in icon)
        }
    }
}
