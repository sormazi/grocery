package app.grocerylist.local

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class TourTarget { Entry, Add, Mic, Row, Stores }

internal val tourExample = Item("milk", id = "tour-example")

internal fun Modifier.tourTarget(targets: MutableMap<TourTarget, Rect>, target: TourTarget) =
    onGloballyPositioned { targets[target] = it.boundsInRoot() }

private class TourStop(val title: String, val targets: List<TourTarget>, val caption: String)

private val tourStops = listOf(
    TourStop("add items", listOf(TourTarget.Entry, TourTarget.Add),
        "Type a grocery and tap +. Separate items with commas to add several at once."),
    TourStop("dictate", listOf(TourTarget.Mic),
        "Tap mic and say “milk, next, eggs.” Microphone access is requested only when you dictate, and only if your setup needs it. With Wispr Flow, dictate into the box and a bulleted or numbered list adds itself."),
    TourStop("check off", listOf(TourTarget.Row),
        "Tap [ ] when it’s in your cart. Tap the name to edit it, or × to delete it."),
    TourStop("stores", listOf(TourTarget.Stores),
        "Save the stores you shop at. When you arrive within 150 meters, Grocery shows what’s still unchecked.")
)

@Composable
internal fun TourOverlay(app: GroceryActivity, targets: Map<TourTarget, Rect>, exampleRow: Boolean) {
    val step = app.onboardingStep.coerceIn(0, TOUR_STEPS - 1)
    val stop = tourStops[step]
    BackHandler { if (step > 0) app.showOnboardingStep(step - 1) else app.finishWalkthrough() }
    val bounds = stop.targets.mapNotNull(targets::get).reduceOrNull { a, b ->
        Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
    }
    val hole by animateRectAsState(bounds ?: Rect.Zero, label = "tour highlight")
    val insets = WindowInsets.safeDrawing
    Canvas(
        Modifier.fillMaxSize()
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
            }
    ) {
        drawRect(Color.Black.copy(alpha = 0.8f))
        if (bounds != null) {
            val cutout = hole.inflate(6.dp.toPx())
            val corner = CornerRadius(8.dp.toPx())
            drawRoundRect(Color.Transparent, cutout.topLeft, cutout.size, corner, blendMode = BlendMode.Clear)
            drawRoundRect(Color.White, cutout.topLeft, cutout.size, corner, style = Stroke(2.dp.toPx()))
        }
    }
    Layout(content = {
        TourCard(app, step, stop, exampleRow)
    }, modifier = Modifier.fillMaxSize()) { measurables, constraints ->
        val margin = 20.dp.roundToPx()
        val gap = 16.dp.roundToPx()
        val top = insets.getTop(this) + gap
        val bottom = constraints.maxHeight - insets.getBottom(this) - gap
        val width = (constraints.maxWidth - 2 * margin).coerceAtLeast(0)
        val card = measurables.first().measure(
            Constraints(minWidth = width, maxWidth = width, maxHeight = (bottom - top).coerceAtLeast(0))
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            val target = bounds?.inflate(6.dp.toPx())
            val y = when {
                target == null -> (constraints.maxHeight - card.height) / 2
                target.center.y < constraints.maxHeight / 2 ->
                    (target.bottom.toInt() + gap).coerceAtMost(bottom - card.height)
                else -> (target.top.toInt() - gap - card.height).coerceAtLeast(top)
            }
            card.place(margin, y)
        }
    }
}

@Composable
private fun TourCard(app: GroceryActivity, step: Int, stop: TourStop, exampleRow: Boolean) {
    Surface(
        shape = RoundedCornerShape(8.dp), color = Color.Black,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface)
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("tour ${step + 1}/$TOUR_STEPS · ${stop.title}",
                Modifier.semantics { heading() }, style = MaterialTheme.typography.bodyLarge)
            Text(
                if (exampleRow && stop.targets == listOf(TourTarget.Row)) "${stop.caption} This example row isn’t saved."
                else stop.caption,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            NavRow(
                back = if (step > 0) ({ app.showOnboardingStep(step - 1) }) else null,
                skip = "skip tour" to { app.showOnboardingStep(TOUR_STEPS) },
                primary = "next" to { app.showOnboardingStep(step + 1) }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NavRow(back: (() -> Unit)?, skip: Pair<String, () -> Unit>?, primary: Pair<String, () -> Unit>, enabled: Boolean = true) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
        verticalArrangement = Arrangement.Center
    ) {
        if (back != null) TextButton(onClick = back) { Text("back") }
        Spacer(Modifier.weight(1f))
        if (skip != null) TextButton(onClick = skip.second) { Text(skip.first) }
        OutlinedButton(
            onClick = primary.second, enabled = enabled,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
        ) { Text(primary.first) }
    }
}

private val setupTitles = listOf("notifications", "precise location", "background location", "test arrival alert")

@Composable
internal fun PermissionSetup(app: GroceryActivity) {
    val step = app.onboardingStep.coerceIn(TOUR_STEPS, ONBOARDING_STEPS - 1)
    val index = step - TOUR_STEPS
    val next = { app.showOnboardingStep(step + 1) }
    BackHandler { app.showOnboardingStep(step - 1) }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("grocery", Modifier.weight(1f), fontFamily = pixel, fontSize = 18.sp)
            TextButton(onClick = app::finishWalkthrough) { Text("skip setup") }
        }
        Text("setup ${index + 1}/${setupTitles.size} · ${setupTitles[index]}",
            Modifier.semantics { heading() }, style = MaterialTheme.typography.bodyLarge)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (index) {
                0 -> {
                    PermissionStatus("notifications", app.alertsEnabled)
                    Text("When you arrive at a saved store, Grocery posts one notification listing what’s still unchecked.")
                    if (!app.alertsEnabled) Text(
                        if (app.notificationsNeedSettings) "Android won’t ask again. In Settings, turn on All Grocery notifications and Store arrivals, then come back."
                        else "Android will ask next. Choose Allow.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text("optional · priority do not disturb", Modifier.padding(top = 8.dp))
                    Text("Lets Store arrivals through Priority Do Not Disturb.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = app::prioritySettings) { Text("priority dnd settings") }
                }
                1 -> {
                    PermissionStatus("precise location", app.preciseEnabled)
                    Text("Precise location lets Grocery save a store where you stand and tell when you’ve arrived.")
                    if (!app.preciseEnabled) Text(
                        if (app.preciseNeedsSettings) "Android won’t ask again. In Settings, open Permissions → Location, allow location, and turn on Use precise location."
                        else "Android will ask next. Choose Precise, then While using the app.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                2 -> {
                    PermissionStatus("background location", app.backgroundEnabled)
                    Text("Background location lets arrival alerts work while Grocery is closed.")
                    if (!app.backgroundEnabled) Text(
                        when {
                            !app.preciseEnabled -> "Allow precise location first."
                            app.backgroundNeedsSettings -> "In Settings, open Permissions → Location and choose Allow all the time."
                            else -> "Android opens location access next. Choose Allow all the time."
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                else -> {
                    Text("Send a sample alert, then tap it to open your shopping list.")
                    TextButton(onClick = app::testArrivalAlert) { Text("Test arrival alert") }
                    Text("Real alerts need a saved store and an arrival there. Your phone’s notification, location, battery, and Do Not Disturb settings can delay or silence them.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Replay the tour anytime under how to use.")
                }
            }
            if (app.status.isNotEmpty()) Text(app.status)
        }
        val granted = when (index) {
            0 -> app.alertsEnabled
            1 -> app.preciseEnabled
            2 -> app.backgroundEnabled
            else -> true
        }
        val action: Pair<String, () -> Unit> = when {
            index == 3 -> "done" to app::finishWalkthrough
            granted -> "next" to next
            index == 0 -> (if (app.notificationsNeedSettings) "open settings" else "allow notifications") to app::notificationSettings
            index == 1 || !app.preciseEnabled ->
                (if (app.preciseNeedsSettings) "open settings" else "allow precise location") to app::allowPreciseLocation
            else -> (if (app.backgroundNeedsSettings) "open settings" else "allow background") to app::allowBackgroundLocation
        }
        Box(Modifier.padding(bottom = 8.dp)) {
            NavRow(
                back = { app.showOnboardingStep(step - 1) },
                skip = if (granted) null else "skip" to next,
                primary = action
            )
        }
    }
}

@Composable
private fun PermissionStatus(name: String, enabled: Boolean) {
    Text("${if (enabled) "[x]" else "[ ]"} $name: ${if (enabled) "on" else "off"}",
        Modifier.semantics { contentDescription = "$name ${if (enabled) "on" else "off"}" })
}
