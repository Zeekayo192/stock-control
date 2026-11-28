package ru.eliseev.stock

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import java.security.MessageDigest
import java.sql.SQLException
import java.time.Instant
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class Auth(secret: String) {
    init {
        require(secret.length >= 32) { "JWT_SECRET must contain at least 32 characters" }
    }

    private val algorithm = Algorithm.HMAC256(secret)
    val verifier =
        JWT.require(algorithm).withIssuer("stock-control").withAudience("stock-mobile").build()

    fun token(id: Long) =
        JWT.create()
            .withSubject(id.toString())
            .withIssuer("stock-control")
            .withAudience("stock-mobile")
            .withIssuedAt(Date.from(Instant.now()))
            .withExpiresAt(Date.from(Instant.now().plusSeconds(28800)))
            .sign(algorithm)
}

fun Application.stockModule(store: Store, auth: Auth, invitation: String) {
    require(invitation.isNotBlank())
    install(ContentNegotiation) { json() }
    install(StatusPages) {
        exception<ApiError> { call, e ->
            call.respond(HttpStatusCode.fromValue(e.status), ErrorDto(e.message))
        }
        exception<SQLException> { call, e ->
            val conflict = e.sqlState == "23505"
            if (!conflict) call.application.log.error("SQLSTATE {}", e.sqlState)
            call.respond(
                if (conflict) HttpStatusCode.Conflict else HttpStatusCode.InternalServerError,
                ErrorDto(
                    if (conflict) "Такой логин, email или номер уже существует"
                    else "Ошибка базы данных"
                ),
            )
        }
        exception<io.ktor.server.plugins.BadRequestException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ErrorDto("Некорректный запрос"))
        }
    }
    install(Authentication) {
        jwt("jwt") {
            verifier(auth.verifier)
            validate {
                if ((it.payload.subject?.toLongOrNull() ?: 0) > 0) JWTPrincipal(it.payload)
                else null
            }
            challenge { _, _ ->
                call.respond(HttpStatusCode.Unauthorized, ErrorDto("Сессия истекла. Войдите снова"))
            }
        }
    }
    routing {
        get("/health") { call.respond(mapOf("status" to "ok", "service" to "stock-control")) }
        post("/register") {
            val r = call.receive<RegisterRequest>()
            if (!MessageDigest.isEqual(r.invitationCode.toByteArray(), invitation.toByteArray()))
                throw ApiError(403, "Неверный код приглашения")
            call.respond(HttpStatusCode.Created, withContext(Dispatchers.IO) { store.register(r) })
        }
        post("/login") {
            val r = call.receive<LoginRequest>()
            val u =
                withContext(Dispatchers.IO) { store.login(r.login, r.password) }
                    ?: throw ApiError(401, "Неверный логин или пароль")
            call.respond(TokenDto(auth.token(u.id), u))
        }
        authenticate("jwt") {
            get("/user/me") {
                val a = call.actor()
                call.respond(withContext(Dispatchers.IO) { store.me(a) })
            }
            get("/products") { call.respond(withContext(Dispatchers.IO) { store.products() }) }
            get("/products/search") {
                val q = call.request.queryParameters["q"].orEmpty()
                if (q.length > 100) invalid("Запрос слишком длинный")
                call.respond(withContext(Dispatchers.IO) { store.products(q) })
            }
            get("/products/{id}") {
                val id = call.id()
                call.respond(
                    withContext(Dispatchers.IO) { store.products().items.find { it.id == id } }
                        ?: throw ApiError(404, "Товар не найден")
                )
            }
            get("/documents") {
                val a = call.actor()
                call.respond(withContext(Dispatchers.IO) { store.list(a) })
            }
            post("/documents") {
                val a = call.actor()
                val r = call.receive<NewDocument>()
                call.respond(
                    HttpStatusCode.Created,
                    withContext(Dispatchers.IO) { store.create(a, r) },
                )
            }
            get("/documents/{id}") {
                val id = call.id()
                val a = call.actor()
                call.respond(withContext(Dispatchers.IO) { store.get(id, a) })
            }
            patch("/documents/{id}") {
                val id = call.id()
                val a = call.actor()
                val r = call.receive<EditDocument>()
                call.respond(withContext(Dispatchers.IO) { store.edit(id, a, r) })
            }
            delete("/documents/{id}") {
                val id = call.id()
                val a = call.actor()
                withContext(Dispatchers.IO) { store.delete(id, a) }
                call.respond(HttpStatusCode.NoContent)
            }
            put("/documents/{id}/lines/{pid}") {
                val id = call.id()
                val a = call.actor()
                val pid = call.id("pid")
                val r = call.receive<QuantityDto>()
                call.respond(withContext(Dispatchers.IO) { store.putLine(id, a, pid, r.quantity) })
            }
            delete("/documents/{id}/lines/{pid}") {
                val id = call.id()
                val a = call.actor()
                val pid = call.id("pid")
                call.respond(withContext(Dispatchers.IO) { store.deleteLine(id, a, pid) })
            }
            post("/documents/{id}/post") {
                val id = call.id()
                val a = call.actor()
                call.respond(withContext(Dispatchers.IO) { store.post(id, a) })
            }
        }
    }
}

private fun ApplicationCall.actor() = principal<JWTPrincipal>()!!.payload.subject.toLong()

private fun ApplicationCall.id(key: String = "id") =
    parameters[key]?.toLongOrNull()?.takeIf { it > 0 }
        ?: throw ApiError(400, "Некорректный идентификатор")

fun main() {
    val auth = Auth(requireNotNull(System.getenv("JWT_SECRET")) { "Set JWT_SECRET" })
    val invite = requireNotNull(System.getenv("INVITATION_CODE")) { "Set INVITATION_CODE" }
    val ds =
        HikariDataSource(
            HikariConfig().apply {
                jdbcUrl =
                    System.getenv("JDBC_URL") ?: "jdbc:postgresql://localhost:5432/stockcontrol"
                username = System.getenv("DB_USER") ?: "stockcontrol"
                password = requireNotNull(System.getenv("DB_PASSWORD"))
                maximumPoolSize = 10
                connectionTimeout = 10000
            }
        )
    val store = Store(ds)
    store.migrate()
    if (System.getenv("SEED_DEMO") == "true")
        store.seed(requireNotNull(System.getenv("DEMO_PASSWORD")))
    Runtime.getRuntime().addShutdownHook(Thread { ds.close() })
    embeddedServer(Netty, port = System.getenv("PORT")?.toInt() ?: 8080, host = "0.0.0.0") {
            stockModule(store, auth, invite)
        }
        .start(wait = true)
}
