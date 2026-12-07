package app.grocerylist.local

import kotlinx.coroutines.delay

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val charcoal = Color.Black
private val ink = Color.White
private val mono = FontFamily.Monospace
private val pixel = FontFamily(Font(R.font.press_start))
private val colors = darkColorScheme(primary = ink, background = charcoal, surface = charcoal, surfaceContainerHigh = Color(0xFF161616), onSurfaceVariant = Color(0xFFCCCCCC))
private val typography = Typography(
    bodyLarge = TextStyle(fontFamily = mono, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = mono, fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontFamily = mono, fontSize = 14.sp)
)

@Composable
internal fun GroceryScreen(app: GroceryActivity) {
    var draft by rememberSaveable { mutableStateOf("") }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    var showVoice by rememberSaveable { mutableStateOf(false) }
    var showStores by rememberSaveable { mutableStateOf(false) }
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    var editName by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(app.openListSignal) {
        if (app.openListSignal > 0) {
            showStores = false
            showHelp = false
            showVoice = false
            editId = null
        }
    }
    val focus = LocalFocusManager.current
    val add = {
        if (draft.isNotBlank()) {
            app.add(draft)
            draft = ""
            focus.clearFocus()
        }
    }

    LaunchedEffect(draft) {
        if (formattedItems(draft) != null) {
            delay(450)
            add()
        }
    }
    MaterialTheme(colorScheme = colors, typography = typography) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("grocery", Modifier.weight(1f), color = ink, fontFamily = pixel, fontSize = 18.sp)
                    Text("${app.items.count { !it.done }} open", style = MaterialTheme.typography.labelLarge)
                }
                Row(
                    Modifier.background(Color.White.copy(alpha = 0.07f), RoundedCornerShape(8.dp)),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(">", Modifier.padding(start = 12.dp), fontFamily = mono)
                    TextField(
                        value = draft, onValueChange = { draft = it },
                        modifier = Modifier.weight(1f), placeholder = { Text("add an item") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { add() }),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                        )
                    )
                    IconButton(onClick = add, modifier = Modifier.semantics { contentDescription = "Add item" }) {
                        Text("+", color = ink, fontSize = 22.sp)
                    }
                    TextButton(onClick = { focus.clearFocus(); app.dictate() },
                        enabled = !app.transcribing, modifier = Modifier.semantics { contentDescription = if (app.recording) "Stop recording" else "Dictate items" }) { Text(if (app.recording) "stop" else "mic") }
                }
                if (app.status.isNotEmpty()) Text(app.status, style = MaterialTheme.typography.bodyMedium)
                LazyColumn(Modifier.weight(1f)) {
                    items(app.items, key = Item::id) { item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(48.dp).toggleable(
                                value = item.done, role = Role.Checkbox, onValueChange = { app.toggle(item) }
                            ).semantics {
                                contentDescription = if (item.done) "Uncheck ${item.name}" else "Check ${item.name}"
                            }, contentAlignment = Alignment.Center) {
                                Text(if (item.done) "[x]" else "[ ]")
                            }
                            Box(
                                Modifier.weight(1f).heightIn(min = 48.dp).clickable {
                                    editId = item.id
                                    editName = item.name
                                },
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Text(item.name, textDecoration = if (item.done) TextDecoration.LineThrough else null,
                                    color = if (item.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                            }
                            IconButton(onClick = { app.delete(item) },
                                modifier = Modifier.semantics { contentDescription = "Delete ${item.name}" }) {
                                Text("×", fontSize = 20.sp)
                            }
                        }
                        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { showStores = true }) { Text("stores (${app.stores.size})") }
                    TextButton(onClick = { showVoice = true }) { Text("voice") }
                    TextButton(onClick = { showHelp = true }) { Text("how to use") }
                    if (app.canUndo) TextButton(onClick = app::undo) { Text("undo add") }
                }
            }
        }
        app.items.firstOrNull { it.id == editId }?.let { item ->
            AlertDialog(
                onDismissRequest = { editId = null }, title = { Text("Edit item") },
                text = { OutlinedTextField(editName, { editName = it }, singleLine = true, label = { Text("Item") }) },
                confirmButton = {
                    TextButton(onClick = { app.edit(item, editName); editId = null }, enabled = editName.isNotBlank()) {
                        Text("Save")
                    }
                },
                dismissButton = { TextButton(onClick = { editId = null }) { Text("Cancel") } }
            )
        }
        if (showVoice) {
            var url by remember { mutableStateOf(app.voiceURL) }
            var token by remember { mutableStateOf(app.voiceToken) }
            AlertDialog(onDismissRequest = { showVoice = false }, title = { Text("voice setup") },
                text = {
                    Column {
                        Text("Short clips go to OpenAI through your transcription relay.")
                        OutlinedTextField(url, { url = it }, label = { Text("HTTPS relay URL") }, singleLine = true)
                        OutlinedTextField(token, { token = it }, label = { Text("Relay token") },
                            singleLine = true, visualTransformation = PasswordVisualTransformation())
                    }
                },
                confirmButton = { TextButton(onClick = { if (app.configureVoice(url, token)) showVoice = false }) { Text("save") } },
                dismissButton = { TextButton(onClick = { showVoice = false }) { Text("cancel") } })
        }
        if (showStores) StoreDialog(app) { showStores = false }
        if (!app.walkthroughSeen || showHelp) {
            val close = { app.finishWalkthrough(); showHelp = false }
            Walkthrough(app, close) { close(); showStores = true }
        }
    }
}

@Composable
private fun Walkthrough(app: GroceryActivity, close: () -> Unit, stores: () -> Unit) {
    AlertDialog(
        onDismissRequest = close, title = { Text("how to use grocery", fontFamily = mono) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("> add an item")
                Text("Type a grocery and tap +. Tap [ ] when you pick it up.")
                Text("Tap mic and say “milk, next, eggs.” Allow microphone access if prompted.")
                TextButton(onClick = app::dictate, enabled = !app.transcribing) {
                    Text(if (app.recording) "stop recording" else "try mic")
                }
                Text("Save a store by address or coordinates. Tap Find address, then Save store. Check that it appears under stores.")
                TextButton(onClick = stores) { Text("open stores") }
                Text("On arrival, the reminder shows unchecked items. If you save your current location, leave the area and return first.")
                ReminderSetup(app)
                if (app.status.isNotEmpty()) Text(app.status)
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("start shopping") } },
        dismissButton = { TextButton(onClick = close) { Text("skip") } }
    )
}

@Composable
private fun ReminderSetup(app: GroceryActivity) {
    Text("store reminders")
    Text("notifications: ${if (app.alertsEnabled) "enabled" else "missing"}")
    Text("precise location: ${if (app.preciseEnabled) "enabled" else "missing"}")
    Text("background location: ${if (app.backgroundEnabled) "enabled" else "missing"}")
    if (!app.alertsEnabled || !app.preciseEnabled) {
        TextButton(onClick = app::enableReminders) { Text("enable reminders") }
    }
    if (!app.alertsEnabled) TextButton(onClick = app::notificationSettings) { Text("notification settings") }
    if (!app.preciseEnabled || !app.backgroundEnabled) {
        Text("In Location permissions, turn on precise location and choose Allow all the time.")
        TextButton(onClick = app::backgroundSettings) { Text("location settings") }
    }
    Text("Optional: allow the Store arrivals channel through Priority Do Not Disturb.")
    TextButton(onClick = app::prioritySettings) { Text("priority dnd settings") }
}

@Composable
private fun StoreDialog(app: GroceryActivity, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var selectedLabel by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    AlertDialog(
        onDismissRequest = close, title = { Text("stores (${app.stores.size})") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (app.stores.isEmpty()) item { Text("no saved stores") }
                items(app.stores, key = Store::id) { store ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(store.name, Modifier.weight(1f))
                        IconButton(onClick = { app.removeStore(store) },
                            modifier = Modifier.semantics { contentDescription = "Remove ${store.name}" }) {
                            Text("×", fontSize = 20.sp)
                        }
                    }
                }
                item {
                    OutlinedTextField(name, { name = it }, label = { Text("Store name") }, singleLine = true)
                    TextButton(onClick = { app.saveStore(name) }, enabled = name.isNotBlank() && !app.saving) {
                        Text("Save current location")
                    }
                    OutlinedTextField(
                        address, { address = it; selectedLabel = null; app.clearMatches() },
                        label = { Text("Street address or coordinates") }, singleLine = true,
                        enabled = !app.saving
                    )
                    TextButton(
                        onClick = {
                            keyboard?.hide()
                            focus.clearFocus(force = true)
                            selectedLabel = null
                            app.findStore(address)
                        },
                        enabled = address.isNotBlank() && !app.saving
                    ) { Text("Find address") }
                    val selected = app.matches.firstOrNull { it.label == selectedLabel }
                        ?: app.matches.singleOrNull()
                    if (app.matches.size > 1) Text("Choose a matching address.")
                    app.matches.forEach { match ->
                        TextButton(onClick = { selectedLabel = match.label }) {
                            Text(if (match == selected) "[x] ${match.label}" else "[ ] ${match.label}")
                        }
                    }
                    if (app.matches.isNotEmpty()) {
                        if (name.isBlank()) Text("Enter a store name to save this location.")
                        Button(
                            onClick = {
                                selected?.let {
                                    if (app.saveMatch(name, it)) {
                                        address = ""
                                        name = ""
                                        selectedLabel = null
                                    }
                                }
                            },
                            enabled = name.isNotBlank() && selected != null
                        ) { Text("Save store") }
                    }
                    if (app.status.isNotEmpty()) Text(app.status)
                    if (app.canSwitchArrivalSound) {
                        TextButton(onClick = app::useArrivalPings) { Text("Use three-ping sound") }
                    }
                    TextButton(onClick = app::testArrivalAlert) { Text("Test arrival alert") }
                    TextButton(onClick = app::notificationSettings) { Text("Arrival sound settings") }
                    ReminderSetup(app)
                }

            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Done") } }
    )
}
