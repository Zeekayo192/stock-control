package ru.eliseev.stockcontrol

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.*

data class LoginRequest(val login: String, val password: String)

data class RegisterRequest(
    val fullName: String,
    val login: String,
    val email: String,
    val password: String,
    val invitationCode: String,
)

data class UserDto(val id: Long, val fullName: String, val login: String, val email: String)

data class TokenDto(val token: String, val user: UserDto)

@Entity(tableName = "products_snapshot")
data class ProductDto(
    @PrimaryKey val id: Long,
    val sku: String,
    val name: String,
    val category: String,
    val unit: String,
    val minStock: String,
    val quantity: String,
)

data class SnapshotDto(val items: List<ProductDto>, val snapshotAt: String)

@Entity data class SnapshotMeta(@PrimaryKey val id: Int = 1, val at: String)

data class NewDocument(val number: String, val type: String, val note: String = "")

data class EditDocument(val number: String, val note: String)

data class QuantityDto(val quantity: String)

data class LineDto(
    val productId: Long,
    val name: String,
    val sku: String,
    val unit: String,
    val quantity: String,
)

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

interface Api {
    @POST("login") suspend fun login(@Body body: LoginRequest): TokenDto

    @POST("register") suspend fun register(@Body body: RegisterRequest): UserDto

    @GET("user/me") suspend fun me(): UserDto

    @GET("products") suspend fun products(): SnapshotDto

    @GET("products/search")
    suspend fun search(@retrofit2.http.Query("q") query: String): SnapshotDto

    @GET("documents") suspend fun documents(): List<DocumentDto>

    @POST("documents") suspend fun create(@Body body: NewDocument): DocumentDto

    @GET("documents/{id}") suspend fun document(@Path("id") id: Long): DocumentDto

    @PATCH("documents/{id}")
    suspend fun edit(@Path("id") id: Long, @Body body: EditDocument): DocumentDto

    @DELETE("documents/{id}") suspend fun delete(@Path("id") id: Long)

    @PUT("documents/{id}/lines/{pid}")
    suspend fun putLine(
        @Path("id") id: Long,
        @Path("pid") pid: Long,
        @Body body: QuantityDto,
    ): DocumentDto

    @DELETE("documents/{id}/lines/{pid}")
    suspend fun deleteLine(@Path("id") id: Long, @Path("pid") pid: Long): DocumentDto

    @POST("documents/{id}/post") suspend fun post(@Path("id") id: Long): DocumentDto
}

@Dao
abstract class CacheDao {
    @androidx.room.Query("SELECT * FROM products_snapshot ORDER BY name")
    abstract suspend fun products(): List<ProductDto>

    @androidx.room.Query("SELECT * FROM SnapshotMeta WHERE id=1")
    abstract suspend fun meta(): SnapshotMeta?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(items: List<ProductDto>)

    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun meta(meta: SnapshotMeta)

    @androidx.room.Query("DELETE FROM products_snapshot") abstract suspend fun deleteProducts()

    @androidx.room.Query("DELETE FROM SnapshotMeta") abstract suspend fun deleteMeta()

    @Transaction
    open suspend fun save(s: SnapshotDto) {
        deleteProducts()
        insert(s.items)
        meta(SnapshotMeta(at = s.snapshotAt))
    }

    @Transaction
    open suspend fun clear() {
        deleteProducts()
        deleteMeta()
    }

    @Transaction
    open suspend fun snapshot(): SnapshotDto? = meta()?.let { SnapshotDto(products(), it.at) }
}

@Database(entities = [ProductDto::class, SnapshotMeta::class], version = 1, exportSchema = false)
abstract class CacheDb : RoomDatabase() {
    abstract fun dao(): CacheDao
}

private val Context.settings by preferencesDataStore("settings")

@Singleton
class Repository @Inject constructor(@ApplicationContext context: Context) {
    private val settings = context.settings
    private val dao =
        Room.databaseBuilder(context, CacheDb::class.java, "stock-snapshot.db").build().dao()
    @Volatile var token: String? = null
    var api: Api = makeApi("http://10.0.2.2:8080/")
        private set

    private val gson = Gson()

    private fun makeApi(url: String): Api {
        val http =
            OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    val b = chain.request().newBuilder()
                    token?.let { b.header("Authorization", "Bearer $it") }
                    chain.proceed(b.build())
                }
                .build()
        return Retrofit.Builder()
            .baseUrl(url)
            .client(http)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(Api::class.java)
    }

    suspend fun loadSettings(): Triple<String, String, List<String>> {
        val s = settings.data.first()
        val url = s[stringPreferencesKey("url")] ?: "http://10.0.2.2:8080/"
        api = makeApi(url)
        return Triple(
            url,
            s[stringPreferencesKey("theme")] ?: "system",
            gson
                .fromJson(s[stringPreferencesKey("history")] ?: "[]", Array<String>::class.java)
                .toList(),
        )
    }

    suspend fun server(url: String) {
        val clean = url.trim()
        val uri = java.net.URI(clean)
        require(
            uri.scheme in listOf("http", "https") &&
                uri.host != null &&
                uri.userInfo == null &&
                uri.rawQuery == null &&
                uri.fragment == null
        ) {
            "Укажите http(s)://адрес:порт"
        }
        require(BuildConfig.DEBUG || uri.scheme == "https") { "Для этой сборки нужен HTTPS" }
        val u = clean.trimEnd('/') + "/"
        val next = makeApi(u)
        settings.edit { it[stringPreferencesKey("url")] = u }
        api = next
    }

    suspend fun theme(value: String) {
        settings.edit { it[stringPreferencesKey("theme")] = value }
    }

    suspend fun history(items: List<String>) {
        settings.edit { it[stringPreferencesKey("history")] = gson.toJson(items.take(10)) }
    }

    suspend fun snapshot(forceOffline: Boolean = false): Pair<SnapshotDto, Boolean> {
        if (forceOffline)
            return (dao.snapshot() ?: throw IOException("Нет сохранённого снимка")) to true
        return try {
            val s = api.products()
            dao.save(s)
            s to false
        } catch (e: IOException) {
            (dao.snapshot() ?: throw e) to true
        }
    }

    suspend fun clearCache() {
        dao.clear()
    }

    suspend fun logout() {
        token = null
        dao.clear()
        history(emptyList())
    }
}
