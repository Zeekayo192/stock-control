package ru.eliseev.stockcontrol

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.*
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.HiltAndroidApp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@HiltAndroidApp class StockApplication : Application()

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { StockApp(viewModel()) }
    }
}

private val light =
    lightColorScheme(
        primary = Color(0xFF087F8C),
        background = Color(0xFFF4F7FA),
        surface = Color.White,
        onSurface = Color(0xFF152A3A),
        secondaryContainer = Color(0xFFDDF2EF),
    )
private val dark =
    darkColorScheme(
        primary = Color(0xFF63D5D1),
        background = Color(0xFF101D29),
        surface = Color(0xFF1B2D3C),
        secondaryContainer = Color(0xFF244D51),
    )

private fun date(s: String?) =
    s?.let {
        runCatching {
                DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
                    .withZone(ZoneId.systemDefault())
                    .format(Instant.parse(it))
            }
            .getOrDefault(it)
    } ?: "—"

private fun kind(s: String) = if (s == "RECEIPT") "Приход" else "Расход"

private fun status(s: String) = if (s == "POSTED") "Проведён" else "Черновик"

@Composable
fun StockApp(vm: StockViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    MaterialTheme(
        colorScheme =
            if (s.theme == "dark" || (s.theme == "system" && isSystemInDarkTheme())) dark else light
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (!s.ready)
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            else if (s.user == null) AuthScreen(s, vm) else key(s.user!!.id) { Workspace(s, vm) }
            if (s.error != null || s.message != null)
                AlertDialog(
                    onDismissRequest = vm::dismiss,
                    title = { Text(if (s.error != null) "Не удалось выполнить" else "Готово") },
                    text = { Text(s.error ?: s.message.orEmpty()) },
                    confirmButton = { TextButton(onClick = vm::dismiss) { Text("Понятно") } },
                )
        }
    }
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    password: Boolean = false,
    enabled: Boolean = true,
) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        visualTransformation =
            if (password && !visible) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions =
            KeyboardOptions(
                keyboardType = if (password) KeyboardType.Password else KeyboardType.Text
            ),
        trailingIcon =
            if (password) {
                {
                    IconButton(onClick = { visible = !visible }) {
                        Icon(
                            if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            "Показать пароль",
                        )
                    }
                }
            } else null,
    )
}

@Composable
private fun AuthScreen(s: UiState, vm: StockViewModel) {
    var register by rememberSaveable { mutableStateOf(false) }
    var login by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var url by rememberSaveable(s.url) { mutableStateOf(s.url) }
    Column(
        Modifier.fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Icon(
            Icons.Default.Inventory2,
            null,
            Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            "Учёт запасов",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
        )
        Text(
            if (register) "Новый сотрудник" else "Войдите в рабочее пространство",
            style = MaterialTheme.typography.titleMedium,
        )
        if (register) {
            Field(name, { name = it }, "ФИО")
            Field(email, { email = it }, "Email")
        }
        Field(login, { login = it }, "Логин")
        Field(password, { password = it }, "Пароль", true)
        if (register) {
            Field(invite, { invite = it }, "Код приглашения")
            Text(
                "Пароль: от 12 символов. Код выдаёт ответственный за сервер.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Button(
            onClick = {
                if (register)
                    vm.register(RegisterRequest(name, login, email, password, invite), url)
                else vm.login(login, password, url)
            },
            enabled = !s.busy && login.isNotBlank() && password.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (s.busy) "Подключаемся…" else if (register) "Создать учётную запись" else "Войти"
            )
        }
        TextButton(
            onClick = {
                register = !register
                password = ""
            },
            enabled = !s.busy,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Text(if (register) "Уже есть аккаунт? Войти" else "Регистрация сотрудника")
        }
        HorizontalDivider()
        Text("Подключение", style = MaterialTheme.typography.titleSmall)
        Field(url, { url = it }, "Адрес сервера", enabled = !s.busy)
        Text(
            "В эмуляторе Android: http://10.0.2.2:8080/\nНа телефоне по USB: http://127.0.0.1:8080/ и adb reverse (см. README).",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Workspace(s: UiState, vm: StockViewModel) {
    val nav = rememberNavController()
    val back by nav.currentBackStackEntryAsState()
    val route = back?.destination?.route ?: "catalog"
    val main = route in listOf("catalog", "documents", "profile")
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (route) {
                            "catalog" -> "Запасы"
                            "documents" -> "Документы"
                            "profile" -> "Профиль"
                            "product/{id}" -> "Карточка товара"
                            "new/{type}" -> "Новый документ"
                            else -> "Документ"
                        },
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    if (!main)
                        IconButton(onClick = { nav.popBackStack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад")
                        }
                },
                actions = {
                    if (route in listOf("catalog", "documents"))
                        IconButton(
                            onClick = { if (route == "catalog") vm.refresh() else vm.loadDocs() },
                            enabled = !s.busy,
                        ) {
                            Icon(Icons.Default.Refresh, "Обновить")
                        }
                },
            )
        },
        bottomBar = {
            if (main)
                NavigationBar {
                    listOf(
                            Triple("catalog", "Запасы", Icons.Default.Inventory2),
                            Triple("documents", "Документы", Icons.Default.Description),
                            Triple("profile", "Профиль", Icons.Default.Person),
                        )
                        .forEach { (r, t, i) ->
                            NavigationBarItem(
                                selected = route == r,
                                enabled = !s.busy,
                                onClick = {
                                    nav.navigate(r) {
                                        popUpTo("catalog") { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(i, null) },
                                label = { Text(t) },
                            )
                        }
                }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (s.offline || s.forceOffline)
                Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(
                        "Офлайн · только просмотр\nСнимок: ${date(s.snapshotAt)}",
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            NavHost(nav, startDestination = "catalog", modifier = Modifier.weight(1f)) {
                composable("catalog") { Catalog(s, vm) { nav.navigate("product/$it") } }
                composable("documents") {
                    LaunchedEffect(Unit) { vm.loadDocs() }
                    Documents(s, { nav.navigate("document/$it") }, { nav.navigate("new/$it") })
                }
                composable("profile") { Profile(s, vm) }
                composable("product/{id}") { entry ->
                    val p =
                        s.products.find {
                            it.id == entry.arguments?.getString("id")?.toLongOrNull()
                        }
                    if (p != null) Product(p, s) { nav.navigate("new/$it") }
                }
                composable("new/{type}") { entry ->
                    NewDoc(entry.arguments?.getString("type") ?: "RECEIPT", s) { n, t, note ->
                        vm.create(n, t, note) {
                            nav.navigate("document/$it") {
                                popUpTo("new/{type}") { inclusive = true }
                            }
                        }
                    }
                }
                composable("document/{id}") { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0
                    LaunchedEffect(id) { if (s.document?.id != id) vm.loadDoc(id) }
                    Document(s, vm, id) { nav.popBackStack() }
                }
            }
        }
    }
}

@Composable
private fun Catalog(s: UiState, vm: StockViewModel, open: (Long) -> Unit) {
    var low by rememberSaveable { mutableStateOf(false) }
    var category by rememberSaveable { mutableStateOf("Все") }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        OutlinedTextField(
            s.query,
            { vm.search(it.take(100)) },
            Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Название или артикул") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = {
                if (s.query.isNotEmpty())
                    IconButton(onClick = { vm.search("") }) {
                        Icon(Icons.Default.Close, "Очистить поиск")
                    }
            },
        )
        if (s.query.isBlank() && s.history.isNotEmpty())
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                s.history.forEach { q ->
                    InputChip(
                        selected = false,
                        onClick = { vm.search(q) },
                        label = { Text(q) },
                        trailingIcon = {
                            Icon(
                                Icons.Default.Close,
                                "Удалить из истории",
                                Modifier.size(16.dp).clickable { vm.historyRemove(q) },
                            )
                        },
                    )
                }
                TextButton(onClick = { vm.historyRemove(null) }) { Text("Очистить") }
            }
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            (listOf("Все") + s.products.map { it.category }.distinct()).forEach { c ->
                FilterChip(
                    selected = c == category,
                    onClick = { category = c },
                    label = { Text(c) },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(low, { low = it })
            Text("Ниже минимального запаса")
        }
        val items =
            s.results.filter {
                (category == "Все" || it.category == category) &&
                    (!low || it.quantity.toBigDecimal() < it.minStock.toBigDecimal())
            }
        Text(
            "${items.size} позиций · обновлено ${date(s.snapshotAt)}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            if (items.isEmpty())
                item {
                    Text(
                        if (s.snapshotAt == null) "Каталог ещё не загружен. Нажмите «Обновить»."
                        else "Ничего не найдено",
                        Modifier.padding(vertical = 32.dp),
                    )
                }
            items(items, key = { it.id }) { p ->
                ElevatedCard(
                    onClick = {
                        vm.rememberSearch()
                        open(p.id)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            p.sku,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(p.name, style = MaterialTheme.typography.titleMedium)
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(p.category, style = MaterialTheme.typography.bodySmall)
                            Text(
                                "${p.quantity} ${p.unit}",
                                fontWeight = FontWeight.Bold,
                                color =
                                    if (p.quantity.toBigDecimal() < p.minStock.toBigDecimal())
                                        MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (p.quantity.toBigDecimal() < p.minStock.toBigDecimal())
                            Text(
                                "Мало на складе · минимум ${p.minStock}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                    }
                }
            }
        }
    }
}

@Composable
private fun Product(p: ProductDto, s: UiState, create: (String) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text(
            p.sku,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(p.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(24.dp)) {
                Text("Остаток на складе")
                Text(
                    "${p.quantity} ${p.unit}",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text("Минимальный запас: ${p.minStock} ${p.unit}")
            }
        }
        Text("Категория: ${p.category}")
        Text("Склад: основной")
        Text("Обновлено: ${date(s.snapshotAt)}", style = MaterialTheme.typography.bodySmall)
        Button(
            onClick = { create("RECEIPT") },
            enabled = !s.busy && !s.offline && !s.forceOffline,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Оформить приход")
        }
        OutlinedButton(
            onClick = { create("ISSUE") },
            enabled = !s.busy && !s.offline && !s.forceOffline,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Оформить расход")
        }
        Text(
            "В документ можно добавить несколько товаров. Остатки изменятся после проведения.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun Documents(s: UiState, open: (Long) -> Unit, create: (String) -> Unit) {
    var filter by rememberSaveable { mutableStateOf("Все") }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { create("RECEIPT") },
                enabled = !s.busy && !s.offline && !s.forceOffline,
                modifier = Modifier.weight(1f),
            ) {
                Text("+ Приход")
            }
            OutlinedButton(
                onClick = { create("ISSUE") },
                enabled = !s.busy && !s.offline && !s.forceOffline,
                modifier = Modifier.weight(1f),
            ) {
                Text("− Расход")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Все", "Черновики", "Проведённые").forEach { t ->
                FilterChip(filter == t, { filter = t }, label = { Text(t) })
            }
        }
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            val docs =
                s.docs.filter {
                    filter == "Все" ||
                        (filter == "Черновики" && it.status == "DRAFT") ||
                        (filter == "Проведённые" && it.status == "POSTED")
                }
            if (docs.isEmpty()) item { Text("Документов пока нет", Modifier.padding(24.dp)) }
            items(docs, key = { it.id }) { d ->
                ElevatedCard(onClick = { open(d.id) }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            "${kind(d.type)} · ${d.number}",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(status(d.status), color = MaterialTheme.colorScheme.primary)
                        Text(
                            "${date(d.createdAt)} · ${d.lines.size} поз.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(d.authorName, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun NewDoc(type: String, s: UiState, save: (String, String, String) -> Unit) {
    var number by rememberSaveable {
        mutableStateOf(
            (if (type == "RECEIPT") "ПР-" else "РС-") +
                java.time.LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyMMdd-HHmmss"))
        )
    }
    var note by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier.padding(24.dp).imePadding().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(kind(type), style = MaterialTheme.typography.headlineMedium)
        Field(number, { number = it.take(50) }, "Номер документа")
        Field(note, { note = it.take(500) }, "Примечание")
        Text("Сначала создайте черновик, затем добавьте товары и проведите документ.")
        Button(
            onClick = { save(number, type, note) },
            enabled = !s.busy && number.isNotBlank() && !s.offline && !s.forceOffline,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Создать черновик")
        }
    }
}

@Composable
private fun Document(s: UiState, vm: StockViewModel, id: Long, back: () -> Unit) {
    val d = s.document?.takeIf { it.id == id }
    if (d == null) {
        Column(Modifier.padding(24.dp)) {
            Text(if (s.busy) "Загружаем документ…" else "Документ не загружен")
            TextButton(onClick = { vm.loadDoc(id) }, enabled = !s.busy) { Text("Повторить") }
        }
        return
    }
    val editable = d.status == "DRAFT" && d.authorId == s.user?.id
    val enabled = editable && !s.busy && !s.offline && !s.forceOffline
    var dialog by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<LineDto?>(null) }
    var qty by remember { mutableStateOf("") }
    var num by remember(d.number) { mutableStateOf(d.number) }
    var note by remember(d.note) { mutableStateOf(d.note) }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            Text(
                "${kind(d.type)} · ${d.number}",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "${status(d.status)} · ${date(d.postedAt?:d.createdAt)}",
                color = MaterialTheme.colorScheme.primary,
            )
            Text(d.authorName, style = MaterialTheme.typography.bodySmall)
            if (d.note.isNotBlank()) Text(d.note)
        }
        if (editable)
            item {
                TextButton(onClick = { dialog = "edit" }, enabled = enabled) {
                    Text("Изменить реквизиты")
                }
            }
        if (d.lines.isEmpty())
            item { Text("Добавьте товары в документ", Modifier.padding(vertical = 24.dp)) }
        items(d.lines, key = { it.productId }) { line ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(line.name, fontWeight = FontWeight.SemiBold)
                        Text(line.sku, style = MaterialTheme.typography.bodySmall)
                        Text(
                            "${line.quantity} ${line.unit}",
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (editable) {
                        IconButton(
                            onClick = {
                                selected = line
                                qty = line.quantity
                                dialog = "qty"
                            },
                            enabled = enabled,
                        ) {
                            Icon(Icons.Default.Edit, "Изменить количество")
                        }
                        IconButton(
                            onClick = { vm.removeLine(d.id, line.productId) },
                            enabled = enabled,
                        ) {
                            Icon(Icons.Default.Delete, "Удалить строку")
                        }
                    }
                }
            }
        }
        if (editable) {
            item {
                OutlinedButton(
                    onClick = { dialog = "choose" },
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Добавить товар")
                }
            }
            item {
                Button(
                    onClick = { dialog = "post" },
                    enabled = enabled && d.lines.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Провести документ")
                }
            }
            item {
                TextButton(onClick = { dialog = "delete" }, enabled = enabled) {
                    Text("Удалить черновик", color = MaterialTheme.colorScheme.error)
                }
            }
        } else
            item {
                Text(
                    "Документ проведён. Его строки и реквизиты защищены от изменений.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
    }
    when (dialog) {
        "choose" ->
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text("Выберите товар") },
                text = {
                    LazyColumn(Modifier.heightIn(max = 400.dp)) {
                        items(s.products) { p ->
                            TextButton(
                                onClick = {
                                    selected =
                                        LineDto(
                                            p.id,
                                            p.name,
                                            p.sku,
                                            p.unit,
                                            d.lines.find { it.productId == p.id }?.quantity ?: "1",
                                        )
                                    qty = selected!!.quantity
                                    dialog = "qty"
                                }
                            ) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(p.name)
                                    Text(
                                        "${p.sku} · ${p.quantity} ${p.unit}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { dialog = "" }) { Text("Закрыть") } },
            )
        "qty" ->
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text(selected?.name.orEmpty()) },
                text = {
                    Column {
                        OutlinedTextField(
                            qty,
                            { qty = it },
                            label = { Text("Количество, ${selected?.unit}") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        )
                        Text(
                            "Положительное число, до 3 знаков после запятой",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            selected?.let { vm.line(id, it.productId, qty) }
                            dialog = ""
                        }
                    ) {
                        Text("Сохранить")
                    }
                },
                dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Отмена") } },
            )
        "edit" ->
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text("Реквизиты") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Field(num, { num = it.take(50) }, "Номер")
                        Field(note, { note = it.take(500) }, "Примечание")
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            vm.edit(id, num, note)
                            dialog = ""
                        }
                    ) {
                        Text("Сохранить")
                    }
                },
                dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Отмена") } },
            )
        "post",
        "delete" ->
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = {
                    Text(if (dialog == "post") "Провести документ?" else "Удалить черновик?")
                },
                text = {
                    Text(
                        if (dialog == "post")
                            "Остатки изменятся для всех строк. После проведения редактирование недоступно."
                        else "Черновик и его строки будут удалены. Остатки не изменятся."
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (dialog == "post") vm.post(id) else vm.delete(id, back)
                            dialog = ""
                        }
                    ) {
                        Text("Подтвердить")
                    }
                },
                dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Отмена") } },
            )
    }
}

@Composable
private fun Profile(s: UiState, vm: StockViewModel) {
    var confirm by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            Icons.Default.AccountCircle,
            null,
            Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(s.user?.fullName.orEmpty(), style = MaterialTheme.typography.headlineSmall)
        Text("@${s.user?.login}")
        Text(s.user?.email.orEmpty())
        HorizontalDivider()
        Text("Оформление", style = MaterialTheme.typography.titleMedium)
        listOf("system" to "Как в системе", "light" to "Светлая тема", "dark" to "Тёмная тема")
            .forEach { (v, t) ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.theme(v) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(s.theme == v, { vm.theme(v) })
                    Text(t)
                }
            }
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Офлайн-просмотр")
                Text("Использовать сохранённый снимок", style = MaterialTheme.typography.bodySmall)
            }
            Switch(s.forceOffline, { vm.offline(it) }, enabled = !s.busy)
        }
        Text("Снимок: ${date(s.snapshotAt)}", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(
            onClick = { confirm = "cache" },
            enabled = !s.busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Очистить кэш")
        }
        TextButton(
            onClick = { confirm = "logout" },
            enabled = !s.busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Выйти из аккаунта")
        }
        Text(
            "Учёт запасов · версия 1.0\nЕлисеев Илья Алексеевич",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    if (confirm.isNotEmpty())
        AlertDialog(
            onDismissRequest = { confirm = "" },
            title = { Text(if (confirm == "cache") "Очистить кэш?" else "Выйти?") },
            text = { Text("Локальный снимок будет удалён. Данные на сервере сохранятся.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (confirm == "cache") vm.clearCache() else vm.logout()
                        confirm = ""
                    }
                ) {
                    Text("Подтвердить")
                }
            },
            dismissButton = { TextButton(onClick = { confirm = "" }) { Text("Отмена") } },
        )
}
