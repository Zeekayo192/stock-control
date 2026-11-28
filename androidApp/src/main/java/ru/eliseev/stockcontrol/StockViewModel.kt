package ru.eliseev.stockcontrol

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonParser
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import retrofit2.HttpException

data class UiState(
    val ready: Boolean = false,
    val user: UserDto? = null,
    val url: String = "http://10.0.2.2:8080/",
    val theme: String = "system",
    val busy: Boolean = false,
    val products: List<ProductDto> = emptyList(),
    val snapshotAt: String? = null,
    val offline: Boolean = false,
    val forceOffline: Boolean = false,
    val docs: List<DocumentDto> = emptyList(),
    val document: DocumentDto? = null,
    val history: List<String> = emptyList(),
    val query: String = "",
    val results: List<ProductDto> = emptyList(),
    val error: String? = null,
    val message: String? = null,
)

@HiltViewModel
class StockViewModel
@Inject
constructor(private val repo: Repository, private val saved: SavedStateHandle) : ViewModel() {
    private val mutable = MutableStateFlow(UiState(query = saved["query"] ?: ""))
    val state = mutable.asStateFlow()
    private var searchJob: Job? = null
    private var session = 0L

    init {
        viewModelScope.launch {
            try {
                val (s, t, h) = repo.loadSettings()
                mutable.update { it.copy(ready = true, url = s, theme = t, history = h) }
            } catch (e: Exception) {
                mutable.update { it.copy(ready = true, error = "Ошибка чтения настроек") }
            }
        }
    }

    fun dismiss() {
        mutable.update { it.copy(error = null, message = null) }
    }

    private fun action(block: suspend () -> Unit) {
        if (state.value.busy) return
        val epoch = session
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (epoch == session) handle(e)
            } finally {
                if (epoch == session) mutable.update { it.copy(busy = false) }
            }
        }
    }

    private suspend fun handle(e: Exception) {
        if (e is HttpException && e.code() == 401 && state.value.user != null) {
            logoutInternal()
            mutable.update { it.copy(error = "Сессия истекла. Войдите снова") }
            return
        }
        val message =
            when (e) {
                is HttpException ->
                    runCatching {
                            JsonParser.parseString(e.response()?.errorBody()?.string())
                                .asJsonObject["error"]
                                .asString
                        }
                        .getOrNull() ?: "Ошибка сервера ${e.code()}"
                is IOException -> "Нет связи с сервером. Проверьте адрес и подключение"
                else -> e.message ?: "Не удалось выполнить действие"
            }
        mutable.update { it.copy(error = message) }
    }

    fun login(login: String, password: String, url: String) = action {
        repo.server(url)
        repo.clearCache()
        val r = repo.api.login(LoginRequest(login.trim(), password))
        repo.token = r.token
        mutable.update {
            it.copy(
                user = r.user,
                url = url.trim().trimEnd('/') + "/",
                products = emptyList(),
                results = emptyList(),
                query = "",
                docs = emptyList(),
                document = null,
            )
        }
        try {
            refreshData()
        } catch (e: IOException) {
            mutable.update {
                it.copy(error = "Вход выполнен, но каталог недоступен. Нажмите «Обновить»")
            }
        }
    }

    fun register(r: RegisterRequest, url: String) = action {
        repo.server(url)
        repo.api.register(r)
        mutable.update { it.copy(message = "Учётная запись создана. Теперь войдите", url = url) }
    }

    private suspend fun refreshData() {
        val (s, offline) = repo.snapshot(state.value.forceOffline)
        mutable.update {
            it.copy(
                products = s.items,
                results = filter(s.items, it.query),
                snapshotAt = s.snapshotAt,
                offline = offline,
            )
        }
    }

    fun refresh() = action {
        refreshData()
        if (!state.value.offline) {
            val docs = repo.api.documents()
            mutable.update { it.copy(docs = docs) }
        }
    }

    fun loadDocs() = action {
        if (state.value.forceOffline) throw IOException()
        val docs = repo.api.documents()
        mutable.update { it.copy(docs = docs) }
    }

    fun loadDoc(id: Long) = action {
        mutable.update { it.copy(document = null) }
        if (state.value.forceOffline) throw IOException()
        val d = repo.api.document(id)
        mutable.update { it.copy(document = d) }
    }

    private fun filter(items: List<ProductDto>, q: String) =
        items.filter { it.name.contains(q, true) || it.sku.contains(q, true) }

    fun search(q: String) {
        saved["query"] = q
        mutable.update { it.copy(query = q, error = null) }
        searchJob?.cancel()
        val epoch = session
        searchJob =
            viewModelScope.launch {
                delay(300)
                try {
                    val result =
                        if (state.value.offline || state.value.forceOffline)
                            filter(state.value.products, q)
                        else repo.api.search(q).items
                    if (epoch == session && state.value.query == q)
                        mutable.update { it.copy(results = result) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    if (epoch == session) {
                        try {
                            refreshData()
                        } catch (f: Exception) {
                            handle(f)
                        }
                    }
                } catch (e: Exception) {
                    if (epoch == session) handle(e)
                }
            }
    }

    fun rememberSearch(q: String = state.value.query) {
        if (q.isBlank()) return
        val h =
            (listOf(q.trim()) + state.value.history.filterNot { it.equals(q.trim(), true) }).take(
                10
            )
        mutable.update { it.copy(history = h) }
        viewModelScope.launch { repo.history(h) }
    }

    fun historyRemove(q: String?) {
        val h = if (q == null) emptyList() else state.value.history - q
        mutable.update { it.copy(history = h) }
        viewModelScope.launch { repo.history(h) }
    }

    fun create(number: String, type: String, note: String, onDone: (Long) -> Unit) = action {
        checkOnline()
        val d = repo.api.create(NewDocument(number, type, note))
        mutable.update { it.copy(document = d) }
        onDone(d.id)
    }

    fun edit(id: Long, number: String, note: String) = action {
        checkOnline()
        val d = repo.api.edit(id, EditDocument(number, note))
        mutable.update { it.copy(document = d, message = "Реквизиты сохранены") }
    }

    fun line(id: Long, pid: Long, quantity: String) = action {
        checkOnline()
        val d = repo.api.putLine(id, pid, QuantityDto(quantity.trim().replace(',', '.')))
        mutable.update { it.copy(document = d, message = "Количество сохранено") }
    }

    fun removeLine(id: Long, pid: Long) = action {
        checkOnline()
        val d = repo.api.deleteLine(id, pid)
        mutable.update { it.copy(document = d) }
    }

    fun delete(id: Long, onDone: () -> Unit) = action {
        checkOnline()
        repo.api.delete(id)
        mutable.update { it.copy(document = null) }
        onDone()
    }

    private fun checkOnline() {
        if (state.value.forceOffline || state.value.offline) throw IOException()
    }

    fun post(id: Long) = action {
        checkOnline()
        val d =
            try {
                repo.api.post(id)
            } catch (e: IOException) {
                try {
                    repo.api.document(id)
                } catch (f: IOException) {
                    throw IOException("Статус неизвестен")
                }
            }
        mutable.update {
            it.copy(
                document = d,
                message =
                    if (d.status == "POSTED") "Документ проведён"
                    else "Документ не проведён. Проверьте связь и повторите",
            )
        }
        try {
            refreshData()
        } catch (e: IOException) {
            mutable.update {
                it.copy(
                    offline = true,
                    message =
                        if (d.status == "POSTED")
                            "Документ подтверждён. Остатки обновятся после восстановления связи"
                        else
                            "Проведение не подтверждено. Обновите документ после восстановления связи",
                )
            }
        }
    }

    fun theme(t: String) {
        mutable.update { it.copy(theme = t) }
        viewModelScope.launch { repo.theme(t) }
    }

    fun offline(value: Boolean) = action {
        mutable.update { it.copy(forceOffline = value) }
        refreshData()
    }

    fun clearCache() = action {
        repo.clearCache()
        mutable.update {
            it.copy(
                products = emptyList(),
                results = emptyList(),
                snapshotAt = null,
                message = "Локальный снимок удалён",
            )
        }
    }

    fun logout() = action { logoutInternal() }

    private suspend fun logoutInternal() {
        session++
        searchJob?.cancel()
        withContext(NonCancellable) { repo.logout() }
        val s = state.value
        mutable.value = UiState(ready = true, url = s.url, theme = s.theme)
        saved["query"] = ""
    }
}
