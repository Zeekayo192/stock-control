package ru.eliseev.stock

import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres

/** Temporary local demo: its database is discarded when the process exits. */
fun main() {
    val pg = EmbeddedPostgres.builder().setServerConfig("unix_socket_directories", "").start()
    val store = Store(pg.postgresDatabase)
    store.migrate()
    store.seed("EliseevDemo2026!")
    val secret = java.util.UUID.randomUUID().toString() + java.util.UUID.randomUUID().toString()
    Runtime.getRuntime().addShutdownHook(Thread { pg.close() })
    embeddedServer(Netty, port = 8080, host = "127.0.0.1") {
            stockModule(store, Auth(secret), "STOCK-DEMO-2026")
        }
        .start(wait = true)
}
