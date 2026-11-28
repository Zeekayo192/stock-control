package ru.eliseev.stock

import java.math.BigDecimal
import kotlinx.serialization.Serializable

@Serializable data class ErrorDto(val error: String)

@Serializable data class LoginRequest(val login: String, val password: String)

@Serializable
data class RegisterRequest(
    val fullName: String,
    val login: String,
    val email: String,
    val password: String,
    val invitationCode: String,
)

@Serializable
data class UserDto(val id: Long, val fullName: String, val login: String, val email: String)

@Serializable data class TokenDto(val token: String, val user: UserDto)

@Serializable
data class ProductDto(
    val id: Long,
    val sku: String,
    val name: String,
    val category: String,
    val unit: String,
    val minStock: String,
    val quantity: String,
)

@Serializable data class SnapshotDto(val items: List<ProductDto>, val snapshotAt: String)

@Serializable data class NewDocument(val number: String, val type: String, val note: String = "")

@Serializable data class EditDocument(val number: String, val note: String = "")

@Serializable data class QuantityDto(val quantity: String)

@Serializable
data class LineDto(
    val productId: Long,
    val name: String,
    val sku: String,
    val unit: String,
    val quantity: String,
)

@Serializable
data class DocumentDto(
    val id: Long,
    val number: String,
    val type: String,
    val status: String,
    val authorId: Long,
    val authorName: String,
    val note: String,
    val createdAt: String,
    val postedAt: String?,
    val lines: List<LineDto>,
)

class ApiError(val status: Int, override val message: String) : RuntimeException(message)

fun invalid(message: String): Nothing = throw ApiError(422, message)

fun quantity(raw: String): BigDecimal {
    if (raw.length > 32) invalid("Слишком большое количество")
    val n = raw.toBigDecimalOrNull() ?: invalid("Введите корректное количество")
    if (
        n <= BigDecimal.ZERO ||
            n.stripTrailingZeros().scale() > 3 ||
            n > BigDecimal("99999999999.999")
    )
        invalid("Количество должно быть положительным, не более 3 знаков после запятой")
    return n
}

fun BigDecimal.display(): String = stripTrailingZeros().toPlainString()
