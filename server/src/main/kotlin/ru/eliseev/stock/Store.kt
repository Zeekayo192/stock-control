package ru.eliseev.stock

import at.favre.lib.crypto.bcrypt.BCrypt
import java.sql.Connection
import java.sql.ResultSet
import java.time.Instant
import java.util.Locale
import javax.sql.DataSource

fun Connection.exec(sql: String, vararg args: Any?): Int =
    prepareStatement(sql).use { s ->
        args.forEachIndexed { i, v -> s.setObject(i + 1, v) }
        s.executeUpdate()
    }

fun <T> Connection.query(sql: String, vararg args: Any?, map: (ResultSet) -> T): List<T> =
    prepareStatement(sql).use { s ->
        args.forEachIndexed { i, v -> s.setObject(i + 1, v) }
        s.executeQuery().use { r -> buildList { while (r.next()) add(map(r)) } }
    }

class Store(private val source: DataSource) {
    fun <T> tx(block: (Connection) -> T): T =
        source.connection.use { c ->
            c.autoCommit = false
            c.transactionIsolation = Connection.TRANSACTION_READ_COMMITTED
            try {
                val r = block(c)
                c.commit()
                r
            } catch (e: Throwable) {
                c.rollback()
                throw e
            }
        }

    fun migrate() = tx { c ->
        c.query("SELECT pg_advisory_xact_lock(728910)") { true }
        javaClass
            .getResource("/schema.sql")!!
            .readText()
            .split(';')
            .filter { it.isNotBlank() }
            .forEach { c.exec(it) }
    }

    private fun user(r: ResultSet) =
        UserDto(
            r.getLong("id"),
            r.getString("full_name"),
            r.getString("login"),
            r.getString("email"),
        )

    fun me(id: Long): UserDto = tx { c ->
        c.query("SELECT * FROM users WHERE id=?", id, map = ::user).firstOrNull()
            ?: throw ApiError(401, "Требуется вход")
    }

    private val dummy = BCrypt.withDefaults().hashToString(12, "not-a-real-password".toCharArray())

    fun login(login: String, password: String): UserDto? {
        if (password.toByteArray().size > 72 || login.length > 50) return null
        val pair = tx { c ->
            c.query("SELECT * FROM users WHERE login=?", login.trim().lowercase(Locale.ROOT)) {
                    user(it) to it.getString("password_hash")
                }
                .firstOrNull()
        }
        val valid = BCrypt.verifyer().verify(password.toCharArray(), pair?.second ?: dummy).verified
        return if (valid) pair?.first else null
    }

    fun register(r: RegisterRequest): UserDto {
        val login = r.login.trim().lowercase(Locale.ROOT)
        val email = r.email.trim().lowercase(Locale.ROOT)
        val name = r.fullName.trim()
        if (!login.matches(Regex("[a-z0-9_.-]{3,50}")))
            invalid("Логин: 3–50 латинских букв, цифр или ._-")
        if (name.length !in 2..150) invalid("Укажите ФИО (2–150 символов)")
        if (email.length > 150 || !email.matches(Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")))
            invalid("Некорректный email")
        if (r.password.length < 12 || r.password.toByteArray().size > 72)
            invalid("Пароль: от 12 символов, до 72 байт UTF-8")
        val hash = BCrypt.withDefaults().hashToString(12, r.password.toCharArray())
        return tx { c ->
            c.query(
                    "INSERT INTO users(full_name,login,email,password_hash) VALUES(?,?,?,?) RETURNING *",
                    name,
                    login,
                    email,
                    hash,
                    map = ::user,
                )
                .single()
        }
    }

    fun products(q: String = ""): SnapshotDto = tx { c ->
        val at = Instant.now().toString()
        val all =
            c.query(
                "SELECT p.*,b.quantity FROM products p JOIN stock_balances b ON b.product_id=p.id ORDER BY p.name"
            ) {
                ProductDto(
                    it.getLong("id"),
                    it.getString("sku"),
                    it.getString("name"),
                    it.getString("category"),
                    it.getString("unit"),
                    it.getBigDecimal("min_stock").display(),
                    it.getBigDecimal("quantity").display(),
                )
            }
        SnapshotDto(all.filter { it.name.contains(q, true) || it.sku.contains(q, true) }, at)
    }

    private fun read(c: Connection, id: Long): DocumentDto {
        val d =
            c.query(
                    "SELECT d.*,u.full_name FROM stock_documents d JOIN users u ON u.id=d.author_id WHERE d.id=?",
                    id,
                ) {
                    DocumentDto(
                        it.getLong("id"),
                        it.getString("number"),
                        it.getString("type"),
                        it.getString("status"),
                        it.getLong("author_id"),
                        it.getString("full_name"),
                        it.getString("note"),
                        it.getTimestamp("created_at").toInstant().toString(),
                        it.getTimestamp("posted_at")?.toInstant()?.toString(),
                        emptyList(),
                    )
                }
                .firstOrNull() ?: throw ApiError(404, "Документ не найден")
        val lines =
            c.query(
                "SELECT l.*,p.name,p.sku,p.unit FROM document_lines l JOIN products p ON p.id=l.product_id WHERE l.document_id=? ORDER BY l.product_id",
                id,
            ) {
                LineDto(
                    it.getLong("product_id"),
                    it.getString("name"),
                    it.getString("sku"),
                    it.getString("unit"),
                    it.getBigDecimal("quantity").display(),
                )
            }
        return d.copy(lines = lines)
    }

    private fun lock(c: Connection, id: Long, actor: Long, editing: Boolean = true): DocumentDto {
        if (
            c.query("SELECT id FROM stock_documents WHERE id=? FOR UPDATE", id) { it.getLong(1) }
                .isEmpty()
        )
            throw ApiError(404, "Документ не найден")
        val d = read(c, id)
        if (d.authorId != actor) throw ApiError(403, "Можно изменять только собственные черновики")
        if (editing && d.status != "DRAFT")
            throw ApiError(409, "Проведённый документ нельзя изменить")
        return d
    }

    fun list(actor: Long): List<DocumentDto> = tx { c ->
        c.query(
                "SELECT id FROM stock_documents WHERE status='POSTED' OR author_id=? ORDER BY created_at DESC,id DESC",
                actor,
            ) {
                it.getLong(1)
            }
            .map { read(c, it) }
    }

    fun get(id: Long, actor: Long): DocumentDto = tx { c ->
        read(c, id).also {
            if (it.status == "DRAFT" && it.authorId != actor)
                throw ApiError(403, "Нет доступа к черновику")
        }
    }

    private fun validate(number: String, note: String) {
        if (number.trim().length !in 1..50 || note.length > 500)
            invalid("Номер: 1–50 символов; примечание: до 500")
    }

    fun create(actor: Long, r: NewDocument): DocumentDto {
        validate(r.number, r.note)
        if (r.type !in listOf("RECEIPT", "ISSUE")) invalid("Неизвестный тип документа")
        return tx { c ->
            val id =
                c.query(
                        "INSERT INTO stock_documents(number,author_id,type,note) VALUES(?,?,?,?) RETURNING id",
                        r.number.trim(),
                        actor,
                        r.type,
                        r.note,
                    ) {
                        it.getLong(1)
                    }
                    .single()
            read(c, id)
        }
    }

    fun edit(id: Long, actor: Long, r: EditDocument): DocumentDto = tx { c ->
        validate(r.number, r.note)
        lock(c, id, actor)
        c.exec("UPDATE stock_documents SET number=?,note=? WHERE id=?", r.number.trim(), r.note, id)
        read(c, id)
    }

    fun delete(id: Long, actor: Long) = tx { c ->
        lock(c, id, actor)
        c.exec("DELETE FROM stock_documents WHERE id=?", id)
        Unit
    }

    fun putLine(id: Long, actor: Long, pid: Long, raw: String): DocumentDto {
        val n = quantity(raw)
        return tx { c ->
            lock(c, id, actor)
            if (c.query("SELECT id FROM products WHERE id=?", pid) { it.getLong(1) }.isEmpty())
                throw ApiError(404, "Товар не найден")
            c.exec(
                "INSERT INTO document_lines(document_id,product_id,quantity) VALUES(?,?,?) ON CONFLICT(document_id,product_id) DO UPDATE SET quantity=excluded.quantity",
                id,
                pid,
                n,
            )
            read(c, id)
        }
    }

    fun deleteLine(id: Long, actor: Long, pid: Long): DocumentDto = tx { c ->
        lock(c, id, actor)
        c.exec("DELETE FROM document_lines WHERE document_id=? AND product_id=?", id, pid)
        read(c, id)
    }

    fun post(id: Long, actor: Long): DocumentDto = tx { c ->
        val d = lock(c, id, actor, false)
        if (d.status == "POSTED") return@tx d
        if (d.lines.isEmpty()) invalid("Добавьте хотя бы один товар")
        // A consistent lock order prevents two documents from overspending the same stock.
        d.lines
            .sortedBy { it.productId }
            .forEach {
                c.query("SELECT id FROM products WHERE id=? FOR UPDATE", it.productId) {
                    it.getLong(1)
                }
            }
        if (d.type == "ISSUE")
            for (line in d.lines) {
                val available =
                    c.query(
                            "SELECT quantity FROM stock_balances WHERE product_id=?",
                            line.productId,
                        ) {
                            it.getBigDecimal(1)
                        }
                        .single()
                if (available < line.quantity.toBigDecimal())
                    throw ApiError(
                        409,
                        "${line.name}: доступно ${available.display()} ${line.unit}",
                    )
            }
        c.exec("UPDATE stock_documents SET status='POSTED',posted_at=now() WHERE id=?", id)
        read(c, id)
    }

    fun seed(password: String) {
        require(password.length >= 12 && password.toByteArray().size <= 72)
        val hash = BCrypt.withDefaults().hashToString(12, password.toCharArray())
        tx { c ->
            c.query("SELECT pg_advisory_xact_lock(728911)") { true }
            if (c.query("SELECT id FROM users LIMIT 1") { true }.isNotEmpty()) return@tx
            val uid =
                c.query(
                        "INSERT INTO users(full_name,login,email,password_hash) VALUES(?,?,?,?) RETURNING id",
                        "Елисеев Илья Алексеевич",
                        "eliseev",
                        "eliseev@example.com",
                        hash,
                    ) {
                        it.getLong(1)
                    }
                    .single()
            val seed =
                listOf(
                    listOf("BOLT-M8-30", "Болт М8×30", "Крепёж", "шт.", "50", "120"),
                    listOf("NUT-M8", "Гайка М8", "Крепёж", "шт.", "100", "80"),
                    listOf("WASH-M8", "Шайба М8", "Крепёж", "шт.", "100", "240"),
                    listOf(
                        "GLOVE-01",
                        "Перчатки рабочие",
                        "Расходные материалы",
                        "пара",
                        "20",
                        "35",
                    ),
                    listOf("TAPE-01", "Лента упаковочная", "Расходные материалы", "шт.", "10", "8"),
                    listOf("DRILL-08", "Сверло 8 мм", "Инструменты", "шт.", "5", "12"),
                )
            val did =
                c.query(
                        "INSERT INTO stock_documents(number,author_id,type,status,note,posted_at) VALUES('ПР-0001',?,'RECEIPT','POSTED','Начальные остатки',now()) RETURNING id",
                        uid,
                    ) {
                        it.getLong(1)
                    }
                    .single()
            seed.forEach { p ->
                val pid =
                    c.query(
                            "INSERT INTO products(sku,name,category,unit,min_stock) VALUES(?,?,?,?,?) RETURNING id",
                            p[0],
                            p[1],
                            p[2],
                            p[3],
                            p[4].toBigDecimal(),
                        ) {
                            it.getLong(1)
                        }
                        .single()
                c.exec("INSERT INTO document_lines VALUES(?,?,?)", did, pid, p[5].toBigDecimal())
            }
        }
    }
}
