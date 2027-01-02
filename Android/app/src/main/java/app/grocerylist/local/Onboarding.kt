package app.grocerylist.local

import android.content.SharedPreferences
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal const val TOUR_CLOSED = -1

internal fun tourNext(step: Int, size: Int): Int = if (step >= size - 1) TOUR_CLOSED else step + 1

internal fun tourBack(step: Int): Int = if (step <= 0) TOUR_CLOSED else step - 1

/**
 * One step of the tutorial, in the order it is shown. The feature itself points at its lesson with `teaches`, which is
 * where the frame is drawn. [sign] is the wording on the feature that the frame must be around.
 *
 * Nothing else has to be done when a feature changes: a lesson that is new or reworded is shown once to everyone who
 * updates. TourTest does what every lesson says and fails when the app no longer works that way, when a lesson has
 * nothing to point at, or when a control turns up that nobody decided about. A release can't be built until it passes.
 */
internal enum class Lesson(val title: String, val body: String, val demo: String?, val sign: String?) {
    Add("add items", "type one, tap a suggestion, or paste a list.", "> milk", "add an item"),
    Speak("speak", "tap mic and say a few. audio goes to google gemini.", "“milk and eggs”", "mic"),
    Check("check off", "tap the box in the store, then done shopping.", "milk", null),
    Lists("lists", "tap the name to switch, share or join. letters show who added what.", "[lists] · shared · 2 open", "lists"),
    // The offer only appears once a chat has a few things in it, so this points at the list it will be about.
    Chat("chat lists", if (BuildConfig.CONVERSATION) "agreed things land on a paper. tap a word to add it, hold to reply."
        else "talk in a shared list. wingding finds what to buy and who gets it.", "wine · Ma", null),
    Home("home", "what you bought is kept here.", "milk · have", "home"),
    // The card only appears once something runs low, so this points at the list it will be on.
    Restock("restock", "once wingding knows your rhythm, it says what's running low.", "milk · every 7 days", null),
    Stores("stores", "save a store to get your list when you arrive.", null, "stores"),
    Settings("settings", "sign in, back up, or see this again.", null, "settings");

    /** What is remembered once it was shown. Different words make it a new lesson. */
    val key get() = "$title: $body"
}

private const val SHOWN = "tourShown"

/** All of it on a phone that never showed the tutorial, and after an update only what is new or changed. */
internal fun lessonsDue(shown: Set<String>): List<Lesson> = Lesson.entries.filter { it.key !in shown }

internal fun SharedPreferences.lessonsShown(): Set<String> = getStringSet(SHOWN, null).orEmpty()

internal fun SharedPreferences.Editor.allLessonsShown(): SharedPreferences.Editor =
    putStringSet(SHOWN, Lesson.entries.map(Lesson::key).toSet())

/** What is asked before the list is first shown. */
internal enum class Setup { Ask, Background, Done }

/**
 * [reached] is how far this phone got before. [missing] is whether Android still has something to ask in the app.
 * Location all the time comes after, because Android only offers it to apps that have precise location already.
 */
internal fun setupStep(reached: Setup, missing: Boolean, precise: Boolean, background: Boolean): Setup = when {
    reached == Setup.Ask && missing -> Setup.Ask
    reached != Setup.Done && precise && !background -> Setup.Background
    else -> Setup.Done
}

/** One permission and what it is for, in the words of the setup screen. */
internal enum class Permission(val title: String, val why: String) {
    Microphone("microphone", "add items by speaking. audio goes to google gemini."),
    Notifications("notifications", "your list when you reach a store, and changes to shared lists."),
    Location("precise location", "save or find stores. finding sends your rough location to a map service.")
}

/** Google Play asks for this, in these terms, before background location is requested. */
internal fun backgroundLocationExplanation(nearbyStores: Boolean = Nearby.available): String =
    "Wingding collects your location in the background, even when the app is closed or not in use, to alert you when you arrive at a store you saved or asked to be reminded about once" +
        if (nearbyStores) " and, if you turn on nearby stores, when a store near you may sell something on your lists." else "."

/** Shown once, before the list. Android's own prompts follow the button, and any answer to them leads on. */
@Composable
internal fun SetupScreen(app: GroceryActivity) {
    AnimatedContent(app.setup, transitionSpec = { handOver() }, label = "setup") { step ->
        Column(Modifier.pageFrame()) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 24.dp, bottom = 16.dp).arrive(0),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                if (app.joined.isNotEmpty() && step != Setup.Background) StatusNote(app.joined)
                Text(if (step == Setup.Background) "store alerts" else "permissions", Modifier.semantics { heading() },
                    fontFamily = titleFont, fontSize = 24.sp, lineHeight = 30.sp, style = TextStyle(lineBreak = LineBreak.Heading))
                if (step == Setup.Background) {
                    // Google Play asks for this, in these terms, before background location is requested.
                    Text(backgroundLocationExplanation())
                } else {
                    app.missingPermissions.forEach {
                        Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(it.title)
                            Note(it.why, quiet = true)
                        }
                    }
                    Note("the rest still works if you turn one down.")
                }
            }
            Column(Modifier.fillMaxWidth().padding(bottom = 16.dp).arrive(1), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (step == Setup.Background) Text("choose \"${app.allTheTime}\".", color = notice)
                NoticeButton("continue", !app.askingSetup, Modifier.fillMaxWidth(), app::continueSetup)
                if (step == Setup.Background) TextButton(app::skipBackground, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("not now") }
            }
        }
    }
}

/** [lessons] is the whole tutorial, or after an update ([update]) only what changed. */
@Composable
internal fun BoxScope.OnboardingOverlay(
    lessons: List<Lesson>,
    update: Boolean,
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
                // What fills the row has words right at its edge, so its frame goes around them. A control has room of its own.
                val side = if (target.width > 200.dp.toPx()) 4.dp.toPx() else 0f
                val left = (target.left - side).coerceIn(0f, size.width)
                val right = (target.right + side).coerceIn(left, size.width)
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
        val current = lessons[step.coerceIn(lessons.indices)]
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
                            (if (update) "new · " else "") + (if (lessons.size > 1) "${step + 1}/${lessons.size} · " else "") + current.title,
                            Modifier.semantics { heading() },
                            fontFamily = titleFont,
                            fontSize = 16.sp,
                            lineHeight = 22.sp
                        )
                        Text(current.body, style = MaterialTheme.typography.bodyMedium)
                        current.demo?.let { demo ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (current == Lesson.Check) DrawnBox(true, Modifier.padding(end = 10.dp))
                                Text(demo, color = muted, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
                TourButtons(
                    onSkip = onSkip,
                    onBack = onBack,
                    onNext = onNext,
                    canGoBack = step > 0,
                    last = step == lessons.lastIndex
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
