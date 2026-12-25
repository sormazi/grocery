package app.grocerylist.local

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal const val TOUR_CLOSED = -1
internal const val TOUR_START = 0

internal const val TARGET_ADD = 0
internal const val TARGET_ITEM = 1
internal const val TARGET_MIC = 2
internal const val TARGET_LISTS = 3
internal const val TARGET_SETTINGS = 4
internal const val TARGET_LIST = 5
internal const val TARGET_STORES = 6

internal enum class OnboardingEntry { Tour, WhatsNew, None }

internal fun onboardingEntry(walkthroughSeen: Boolean, whatsNewSeen: Boolean): OnboardingEntry = when {
    !walkthroughSeen -> OnboardingEntry.Tour
    !whatsNewSeen -> OnboardingEntry.WhatsNew
    else -> OnboardingEntry.None
}

internal fun tourNext(step: Int, size: Int): Int = if (step >= size - 1) TOUR_CLOSED else step + 1

internal fun tourBack(step: Int): Int = if (step <= 0) TOUR_CLOSED else step - 1

internal fun reminderStatusLines(alerts: Boolean, precise: Boolean, background: Boolean): List<String> = listOf(
    "notifications · ${if (alerts) "enabled" else "missing"}",
    "precise location · ${if (precise) "enabled" else "missing"}",
    "background location · ${if (background) "enabled" else "missing"}"
)

internal data class TourStep(
    val title: String,
    val body: String,
    val demo: String? = null,
    val target: Int,
    val permissionActions: Boolean = false
)

internal val tourSteps = listOf(
    TourStep(
        "add an item",
        "Type a grocery in the field, then tap + or press Done. Try milk, eggs, or bread — one per line or separated by commas.",
        "> milk",
        TARGET_ADD
    ),
    TourStep(
        "check things off",
        "Tap [ ] when you pick something up. Checked items wait under > purchased until you confirm them.",
        "[ ] milk · sample only",
        TARGET_ITEM
    ),
    TourStep(
        "speak your list",
        "Tap mic to dictate. Gemini can turn “milk and eggs” into separate items, and Wispr can type a list into the field. Microphone access is requested only when you use it.",
        "voice · “milk, eggs” → milk · eggs",
        TARGET_MIC
    ),
    TourStep(
        "switch lists",
        "Tap the active list below the title to switch between your personal list and shared lists. Personal stays on this phone; shared lists sync with members.",
        "personal list · 3 open\nshared · camping · 2 open",
        TARGET_LISTS
    ),
    TourStep(
        "create a shared list",
        "In lists, choose > new list. Make a temporary list for a trip or event; temporary lists skip restock predictions and can be deleted when done.",
        "> new list · beach trip · temporary",
        TARGET_LISTS
    ),
    TourStep(
        "invite and join",
        "Invite members from a shared list using Android share. When someone sends a link or code, open lists and review it before joining. Shared: list items, home inventory and purchase history. Personal: stores, reminders and device settings.",
        "grocerylist://join/…",
        TARGET_LISTS
    ),
    TourStep(
        "home inventory",
        "Settings holds home inventory. Confirming purchases moves checked items there; undo brings a trip back. You can edit rooms and levels anytime.",
        "kitchen · milk · have",
        TARGET_SETTINGS
    ),
    TourStep(
        "predict restocks",
        "When purchase history shows a rhythm, a > running low? suggestion appears above the checklist. Temporary lists skip predictions. Sample preview only.",
        "> running low?\n[+] milk · usually every 7d",
        TARGET_LIST
    ),
    TourStep(
        "store reminders",
        "Save a store, then allow notifications and location when asked. Grocery alerts you on arrival with unchecked items. If access was denied, open Android settings here and come back to refreshed status.",
        "store · market · arrival reminder",
        TARGET_STORES,
        permissionActions = true
    )
)

@Composable
internal fun BoxScope.OnboardingOverlay(
    app: GroceryActivity,
    step: Int,
    target: Rect?,
    onSkip: () -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit
) {
    val current = tourSteps[step.coerceIn(tourSteps.indices)]
    var overlayHeight by remember { mutableIntStateOf(0) }
    val targetLow = (target?.center?.y ?: 0f) > overlayHeight / 2f
    BoxWithConstraints(Modifier.matchParentSize()) {
        val panelMaxHeight = maxHeight * .58f
        Canvas(
            Modifier.matchParentSize().onSizeChanged { overlayHeight = it.height }
                .pointerInput(Unit) { detectTapGestures {} }
        ) {
            val shade = Color.Black.copy(alpha = .77f)
            if (target == null || target.width <= 0f || target.height <= 0f) drawRect(shade)
            else {
                val left = target.left.coerceIn(0f, size.width)
                val right = target.right.coerceIn(left, size.width)
                val top = target.top.coerceIn(0f, size.height)
                val bottom = target.bottom.coerceIn(top, size.height)
                drawRect(shade, size = Size(size.width, top))
                drawRect(shade, Offset(0f, bottom), Size(size.width, size.height - bottom))
                drawRect(shade, Offset(0f, top), Size(left, bottom - top))
                drawRect(shade, Offset(right, top), Size(size.width - right, bottom - top))
                drawRect(Color.White, Offset(left, top), Size(right - left, bottom - top), style = Stroke(2.dp.toPx()))
            }
        }
        Surface(
            modifier = Modifier.align(if (targetLow) Alignment.TopCenter else Alignment.BottomCenter)
                .safeDrawingPadding().padding(16.dp).widthIn(max = 440.dp).fillMaxWidth()
                .heightIn(max = panelMaxHeight),
            shape = RectangleShape,
            color = Color(0xFF161616),
            contentColor = ink
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Only the text scrolls, so the buttons stay visible on short screens. Each step starts at the top.
                key(step) {
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "${step + 1}/${tourSteps.size} · ${current.title}",
                            Modifier.semantics { heading() },
                            fontFamily = pixel,
                            fontSize = 10.sp
                        )
                        Text(current.body, style = MaterialTheme.typography.bodyMedium)
                        current.demo?.let { demo ->
                            HorizontalDivider(color = ink.copy(alpha = .15f))
                            Text("demo · temporary preview", fontFamily = pixel, fontSize = 8.sp)
                            Text(demo, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (current.permissionActions) ReminderTourActions(app)
                    }
                }
                TourButtons(
                    onSkip = onSkip,
                    onBack = onBack,
                    onNext = onNext,
                    canGoBack = step > 0,
                    last = step == tourSteps.lastIndex
                )
            }
        }
    }
}

@Composable
private fun ReminderTourActions(app: GroceryActivity) {
    HorizontalDivider(color = ink.copy(alpha = .15f))
    reminderStatusLines(app.alertsEnabled, app.preciseEnabled, app.backgroundEnabled).forEach {
        Text(it, style = MaterialTheme.typography.bodyMedium)
    }
    if (!app.alertsEnabled) {
        TextButton(onClick = app::notificationSettings) { Text("> allow notifications") }
    }
    if (!app.preciseEnabled) {
        TextButton(onClick = app::preciseLocationForTour) { Text("> allow precise location") }
    }
    if (!app.backgroundEnabled) {
        TextButton(onClick = app::backgroundSettings) { Text("> location settings") }
    }
    TextButton(onClick = app::testArrivalAlert) { Text("> test arrival alert") }
    TextButton(onClick = app::prioritySettings) { Text("> priority dnd settings") }
    Text("permission changes apply when you return to grocery.", style = MaterialTheme.typography.bodyMedium)
    if (app.status.isNotBlank()) Text(app.status, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun TourButtons(
    onSkip: () -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
    canGoBack: Boolean,
    last: Boolean
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = onSkip) { Text("skip") }
        if (canGoBack) TextButton(onClick = onBack) { Text("back") }
        TextButton(onClick = onNext) { Text(if (last) "done" else "next") }
    }
}
