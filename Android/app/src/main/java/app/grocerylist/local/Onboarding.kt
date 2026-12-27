package app.grocerylist.local

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
internal const val TARGET_KITCHEN = 4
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

internal data class TourStep(
    val title: String,
    val body: String,
    val demo: String? = null,
    val target: Int
)

internal val tourSteps = listOf(
    TourStep("add items", "type one, or paste a list.", "> milk", TARGET_ADD),
    TourStep("speak", "tap mic and say a few. audio goes to google gemini.", "“milk and eggs”", TARGET_MIC),
    TourStep("check off", "tap [ ] in the store, then confirm under purchased.", "[x] milk", TARGET_ITEM),
    TourStep("lists", "tap the name to switch, create, join or invite.", "[lists] · shared · 2 open", TARGET_LISTS),
    TourStep("home", "what you confirmed is kept here.", "milk · have", TARGET_KITCHEN),
    TourStep("restock", "once grocery knows your rhythm, it says what's running low.", "milk · every 7 days", TARGET_LIST),
    TourStep("stores", "save a store to get your list when you arrive.", null, TARGET_STORES)
)

@Composable
internal fun BoxScope.OnboardingOverlay(
    step: Int,
    spot: Rect?,
    onSkip: () -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit
) {
    // The frame glides from one thing to the next.
    val glide by animateRectAsState(spot ?: Rect.Zero, gliding(), label = "spot")
    val target = if (spot == null) null else glide
    var overlayHeight by remember { mutableIntStateOf(0) }
    val targetLow = (spot?.center?.y ?: 0f) > overlayHeight / 2f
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
        AnimatedContent(step to targetLow, Modifier.matchParentSize(), transitionSpec = { handOver() }, label = "step") { (step, targetLow) ->
        val current = tourSteps[step.coerceIn(tourSteps.indices)]
        Box(Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier.align(if (targetLow) Alignment.TopCenter else Alignment.BottomCenter).arrive(0)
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
                            Text(demo, color = muted, style = MaterialTheme.typography.bodyMedium)
                        }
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
    }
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
        if (!last) TextButton(onClick = onSkip) { Text("skip") }
        if (canGoBack) TextButton(onClick = onBack) { Text("back") }
        TextButton(onClick = onNext) { Text(if (last) "done" else "next") }
    }
}
