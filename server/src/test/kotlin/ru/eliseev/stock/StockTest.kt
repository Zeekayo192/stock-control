package ru.eliseev.stock

import io.ktor.client.call.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.testing.*
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import java.util.concurrent.*
import kotlin.test.*
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StockTest {
    private lateinit var pg: EmbeddedPostgres
    private lateinit var store: Store
    private var uid = 0L
    private var bolt = 0L
    private var nut = 0L

    @BeforeAll
    fun start() {
        pg = EmbeddedPostgres.builder().setServerConfig("unix_socket_directories", "").start()
        store = Store(pg.postgresDatabase)
        store.migrate()
    }

    @AfterAll
    fun stop() {
        if (::pg.isInitialized) pg.close()
    }

    @BeforeEach
    fun reset() {
        store.tx {
            it.exec(
                "TRUNCATE document_lines,stock_documents,products,users RESTART IDENTITY CASCADE"
            )
        }
        store.seed("EliseevDemo2026!")
        uid = store.login("eliseev", "EliseevDemo2026!")!!.id
        bolt = store.products().items.single { it.sku == "BOLT-M8-30" }.id
        nut = store.products().items.single { it.sku == "NUT-M8" }.id
    }

    private fun doc(n: String, t: String, q: String, p: Long = bolt): DocumentDto {
        val d = store.create(uid, NewDocument(n, t))
        return store.putLine(d.id, uid, p, q)
    }

    private fun balance(p: Long = bolt) = store.products().items.single { it.id == p }.quantity

    @Test
    fun `receipt issue and repeated posting change balance once`() {
        val r = doc("ПР-2", "RECEIPT", "50")
        assertEquals("120", balance())
        store.post(r.id, uid)
        assertEquals("170", balance())
        store.post(r.id, uid)
        assertEquals("170", balance())
        val i = doc("РС-1", "ISSUE", "30")
        store.post(i.id, uid)
        assertEquals("140", balance())
        assertEquals(409, assertFailsWith<ApiError> { store.putLine(i.id, uid, bolt, "1") }.status)
        val bad = doc("РС-2", "ISSUE", "200")
        assertEquals(409, assertFailsWith<ApiError> { store.post(bad.id, uid) }.status)
        assertEquals("140", balance())
        assertEquals("DRAFT", store.get(bad.id, uid).status)
    }

    @Test
    fun `insufficient stock rolls back every line`() {
        val d = doc("MULTI", "ISSUE", "10")
        store.putLine(d.id, uid, nut, "81")
        assertFailsWith<ApiError> { store.post(d.id, uid) }
        assertEquals("120", balance())
        assertEquals("80", balance(nut))
        assertEquals("DRAFT", store.get(d.id, uid).status)
    }

    @Test
    fun `concurrent issues cannot overspend`() {
        val a = doc("A", "ISSUE", "80")
        val b = doc("B", "ISSUE", "80")
        val pool = Executors.newFixedThreadPool(2)
        val gate = CountDownLatch(1)
        try {
            val futures =
                listOf(a, b).map { d ->
                    pool.submit(
                        Callable {
                            gate.await()
                            try {
                                store.post(d.id, uid)
                                200
                            } catch (e: ApiError) {
                                e.status
                            }
                        }
                    )
                }
            gate.countDown()
            assertEquals(listOf(200, 409), futures.map { it.get(20, TimeUnit.SECONDS) }.sorted())
            assertEquals("40", balance())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `concurrent retry of one document is idempotent`() {
        val d = doc("RETRY", "RECEIPT", "5")
        val pool = Executors.newFixedThreadPool(2)
        val gate = CountDownLatch(1)
        try {
            val fs =
                (1..2).map {
                    pool.submit(
                        Callable {
                            gate.await()
                            store.post(d.id, uid).status
                        }
                    )
                }
            gate.countDown()
            fs.forEach { assertEquals("POSTED", it.get(20, TimeUnit.SECONDS)) }
            assertEquals("125", balance())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `drafts are private and posted documents immutable`() {
        val other =
            store.register(
                RegisterRequest(
                    "Другой сотрудник",
                    "other",
                    "other@example.com",
                    "OtherPassword2026!",
                    "code",
                )
            )
        val d = doc("PRIVATE", "RECEIPT", "1")
        assertFalse(store.list(other.id).any { it.id == d.id })
        assertEquals(403, assertFailsWith<ApiError> { store.get(d.id, other.id) }.status)
        assertEquals(403, assertFailsWith<ApiError> { store.post(d.id, other.id) }.status)
        store.post(d.id, uid)
        assertEquals("POSTED", store.get(d.id, other.id).status)
        assertEquals(409, assertFailsWith<ApiError> { store.delete(d.id, uid) }.status)
        assertEquals(
            409,
            assertFailsWith<ApiError> { store.edit(d.id, uid, EditDocument("changed")) }.status,
        )
    }

    @Test
    fun `quantities validate without rounding`() {
        val d = doc("PRECISION", "RECEIPT", "0.001")
        store.post(d.id, uid)
        assertEquals("120.001", balance())
        listOf("0", "-1", "1.0001", "NaN", "100000000000").forEach {
            assertFailsWith<ApiError> { quantity(it) }
        }
    }

    @Test
    fun `search is case insensitive and drafts can be edited and deleted`() {
        assertEquals(1, store.products("bolt-m8").items.size)
        assertEquals(1, store.products("бОЛт").items.size)
        val d = doc("EDIT", "RECEIPT", "2")
        assertEquals("RENAMED", store.edit(d.id, uid, EditDocument("RENAMED", "note")).number)
        assertTrue(store.deleteLine(d.id, uid, bolt).lines.isEmpty())
        assertFailsWith<ApiError> { store.post(d.id, uid) }
        store.delete(d.id, uid)
        assertEquals(404, assertFailsWith<ApiError> { store.get(d.id, uid) }.status)
    }

    @Test
    fun `HTTP authentication registration and validation`() = testApplication {
        application { stockModule(store, Auth("a".repeat(40)), "invite-test") }
        val c = createClient { install(ContentNegotiation) { json() } }
        assertEquals(HttpStatusCode.Unauthorized, c.get("/products").status)
        assertEquals(
            HttpStatusCode.Forbidden,
            c.post("/register") {
                    contentType(ContentType.Application.Json)
                    setBody(
                        RegisterRequest(
                            "Test User",
                            "test",
                            "test@example.com",
                            "Password2026!",
                            "wrong",
                        )
                    )
                }
                .status,
        )
        assertEquals(
            HttpStatusCode.Created,
            c.post("/register") {
                    contentType(ContentType.Application.Json)
                    setBody(
                        RegisterRequest(
                            "Test User",
                            "test",
                            "test@example.com",
                            "Password2026!",
                            "invite-test",
                        )
                    )
                }
                .status,
        )
        assertEquals(
            HttpStatusCode.Unauthorized,
            c.post("/login") {
                    contentType(ContentType.Application.Json)
                    setBody(LoginRequest("eliseev", "wrong"))
                }
                .status,
        )
        val token =
            c.post("/login") {
                    contentType(ContentType.Application.Json)
                    setBody(LoginRequest("eliseev", "EliseevDemo2026!"))
                }
                .body<TokenDto>()
                .token
        assertEquals(6, c.get("/products") { bearerAuth(token) }.body<SnapshotDto>().items.size)
        val d =
            c.post("/documents") {
                    bearerAuth(token)
                    contentType(ContentType.Application.Json)
                    setBody(NewDocument("HTTP", "ISSUE"))
                }
                .body<DocumentDto>()
        assertEquals(
            HttpStatusCode.UnprocessableEntity,
            c.put("/documents/${d.id}/lines/$bolt") {
                    bearerAuth(token)
                    contentType(ContentType.Application.Json)
                    setBody(QuantityDto("0"))
                }
                .status,
        )
        c.put("/documents/${d.id}/lines/$bolt") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(QuantityDto("30"))
        }
        assertEquals(
            "POSTED",
            c.post("/documents/${d.id}/post") { bearerAuth(token) }.body<DocumentDto>().status,
        )
        assertEquals("90", balance())
    }
}
