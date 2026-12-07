package app.grocerylist.local

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val stepTitles = listOf("try the list", "save a store", "enable arrival alerts", "try an alert")

@Composable
internal fun Onboarding(app: GroceryActivity, selectedStoreId: String?, finish: () -> Unit, openStores: () -> Unit) {
    val step = app.onboardingStep
    val last = step == ONBOARDING_STEPS - 1
    BackHandler { if (step > 0) app.showOnboardingStep(step - 1) else finish() }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("grocery", Modifier.weight(1f), fontFamily = pixel, fontSize = 18.sp)
            TextButton(onClick = finish) { Text("skip") }
        }
        Text("setup ${step + 1}/$ONBOARDING_STEPS · ${stepTitles[step]}",
            Modifier.semantics { heading() }, style = MaterialTheme.typography.bodyLarge)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (step) {
                0 -> PracticeStep(app)
                1 -> StoreStep(app, selectedStoreId, openStores)
                2 -> AlertsStep(app)
                else -> TestAlertStep(app)
            }
            if (app.status.isNotEmpty()) Text(app.status)
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (step > 0) TextButton(onClick = { app.showOnboardingStep(step - 1) }) { Text("back") }
            Spacer(Modifier.weight(1f))
            OutlinedButton(
                onClick = { if (last) finish() else app.showOnboardingStep(step + 1) },
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
            ) { Text(if (last) "start shopping" else "next") }
        }
    }
}

@Composable
private fun PracticeStep(app: GroceryActivity) {
    var draft by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val add = {
        if (draft.isNotBlank()) {
            app.addPractice(draft)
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
    Text("Practice items stay here. Your real list is unchanged.")
    Text(when {
        app.practiceItems.isEmpty() -> "> Type a practice item, like milk, and tap +."
        app.practiceItems.none(Item::done) -> "> Now tap [ ] to check it off."
        else -> "> Checked off. That is the whole list."
    })
    Row(
        Modifier.background(Color.White.copy(alpha = 0.07f), RoundedCornerShape(8.dp)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(">", Modifier.padding(start = 12.dp))
        TextField(
            value = draft, onValueChange = { draft = it },
            modifier = Modifier.weight(1f), placeholder = { Text("practice item") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
            )
        )
        IconButton(onClick = add, modifier = Modifier.semantics { contentDescription = "Add practice item" }) {
            Text("+", fontSize = 22.sp)
        }
    }
    app.practiceItems.forEach { item ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).toggleable(
                value = item.done, role = Role.Checkbox, onValueChange = { app.togglePractice(item) }
            ).semantics {
                contentDescription = if (item.done) "Uncheck ${item.name}" else "Check ${item.name}"
            }, contentAlignment = Alignment.Center) { Text(if (item.done) "[x]" else "[ ]") }
            Text(item.name, Modifier.weight(1f), textDecoration = if (item.done) TextDecoration.LineThrough else null,
                color = if (item.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            IconButton(onClick = { app.deletePractice(item) },
                modifier = Modifier.semantics { contentDescription = "Delete ${item.name}" }) { Text("×", fontSize = 20.sp) }
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
    }
    Text("Optional: try the mic. Say “milk, next, eggs.”", Modifier.padding(top = 8.dp))
    Text(
        if (app.usesRelayDictation) "Your voice relay records a short clip, so Android asks for microphone access the first time."
        else "Your phone’s speech recognizer listens and handles its own microphone access."
    )
    TextButton(onClick = { focus.clearFocus(); app.dictate(practice = true) }, enabled = !app.transcribing) {
        Text(if (app.recording) "stop recording" else "try mic")
    }
}

@Composable
private fun StoreStep(app: GroceryActivity, selectedStoreId: String?, openStores: () -> Unit) {
    Text("Save the store you shop at. Grocery shows your list when you arrive within 150 meters.")
    Text("In Stores, tap a saved store, save your current location, or find an address.")
    val selected = app.stores.firstOrNull { it.id == selectedStoreId }
    Text(when {
        selected != null -> "store: ${selected.name}"
        app.stores.isNotEmpty() -> "saved stores: ${app.stores.size}"
        else -> "no saved stores yet"
    })
    TextButton(onClick = openStores) { Text("open stores") }
    Text("No store yet? Tap next to skip. You can add one later under stores.")
}

@Composable
private fun AlertsStep(app: GroceryActivity) {
    Text("Arrival alerts need three permissions. Each one is explained before Android asks. You can finish without them.")
    PermissionRow(
        "notifications", app.alertsEnabled,
        "Shows your unchecked items on arrival.",
        if (app.notificationsNeedSettings) "notification settings" else "allow notifications",
        app::notificationSettings
    )
    PermissionRow(
        "precise location", app.preciseEnabled,
        "Saves a store where you stand and detects arrival accurately. Choose Precise when Android asks.",
        if (app.preciseNeedsSettings) "location settings" else "allow precise location",
        app::allowPreciseLocation
    )
    PermissionRow(
        "background location", app.backgroundEnabled,
        "Lets alerts work while Grocery is closed. In Android settings, open Permissions → Location and choose Allow all the time.",
        "location settings",
        app::backgroundSettings
    )
    Text("optional · priority do not disturb", Modifier.padding(top = 8.dp))
    Text("Lets Store arrivals through Priority Do Not Disturb.")
    TextButton(onClick = app::prioritySettings) { Text("priority dnd settings") }
}

@Composable
private fun PermissionRow(name: String, enabled: Boolean, why: String, action: String, request: () -> Unit) {
    Column(Modifier.padding(top = 8.dp)) {
        Text("${if (enabled) "[x]" else "[ ]"} $name: ${if (enabled) "on" else "off"}",
            Modifier.semantics { contentDescription = "$name ${if (enabled) "on" else "off"}" })
        Text(why, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!enabled) TextButton(onClick = request) { Text(action) }
    }
}

@Composable
private fun TestAlertStep(app: GroceryActivity) {
    Text("Send a sample alert. Tap it to open your shopping list.")
    TextButton(onClick = app::testArrivalAlert) { Text("Test arrival alert") }
    Text("Real alerts need a saved store and an arrival there. Your phone’s notification, location, battery, and Do Not Disturb settings can delay or silence them.")
    Text("Reopen this setup anytime under how to use.")
}
