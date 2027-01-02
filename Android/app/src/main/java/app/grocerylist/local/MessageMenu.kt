package app.grocerylist.local

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

internal val quickReactions = listOf("👍", "❤️", "😂", "😮", "🙏", "👎")

/**
 * Anchored press-and-hold menu for a conversation message.
 * Measures emoji row, message copy (with quote if present), and actions first, then places them
 * starting at the message's real window position (minus the top inset), moving up only as far as
 * needed to fit. Shortens the message copy first before letting actions scroll.
 * Dims the rest to black 72%, no title and no close row. Back or tap outside closes.
 * Delete uses the undo bar instead of a confirmation dialog.
 */
@Composable
internal fun MessageMenu(
    message: ChatMessage,
    authorName: String,
    myReaction: String?,
    canEdit: Boolean,
    canDelete: Boolean,
    onReact: (String) -> Unit,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    putOnListLabel: String? = null,
    onPutOnList: (() -> Unit)? = null,
    mine: Boolean = false,
    anchorBounds: Rect? = null,
    quoted: Pair<String?, String>? = null,
    editLabel: String = "edit"
) {
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val menuWidth: Dp = if (fontScale >= 1.3f) 288.dp else 216.dp
    val actionHeight: Dp = if (fontScale >= 1.3f) 56.dp else 48.dp
    val msgFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { msgFocus.requestFocus() } }
    // The dialog itself gets no bar sizes, so measure the free height from the activity's window.
    val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val edge = with(density) { 12.dp.roundToPx() }
    val topInsetPx = bars.getTop(density) + edge
    val free = LocalView.current.rootView.height - topInsetPx - bars.getBottom(density) - edge

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnBackPress = true)
    ) {
        BackHandler(onBack = onDismiss)
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(onClick = onDismiss)
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            val emojiContent: @Composable () -> Unit = {
                Row(
                    Modifier.height(52.dp)
                        .background(surfaceRaised, RoundedCornerShape(26.dp))
                        .clickable(enabled = false) {},
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val emojiDp = with(density) { 26.dp.toSp() }
                    quickReactions.forEach { emoji ->
                        val picked = myReaction == emoji
                        Box(
                            Modifier.size(48.dp)
                                .clip(CircleShape)
                                .background(if (picked) ownReactionBg else Color.Transparent, CircleShape)
                                .clickable(role = Role.Button) {
                                    onReact(if (picked) "" else emoji)
                                    onDismiss()
                                }
                                .semantics {
                                    selected = picked
                                    contentDescription = if (picked) "remove reaction $emoji, your reaction" else "react with $emoji"
                                    if (picked) stateDescription = "selected"
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(emoji, fontSize = emojiDp)
                        }
                    }
                }
            }

            val bubbleContent: @Composable (Modifier) -> Unit = { sizeMod ->
                Column(
                    Modifier.widthIn(max = 300.dp)
                        .heightIn(min = 40.dp)
                        .then(sizeMod)
                        .background(if (mine) Color(0xFF333333) else Color(0xFF1C1C1C), RoundedCornerShape(18.dp))
                        .focusRequester(msgFocus)
                        .semantics {
                            contentDescription = buildString {
                                append("${authorName.ifBlank { "member" }}: ${message.text}")
                                quoted?.let { (qWho, qText) ->
                                    append(if (qWho == null) ", replying to $qText" else ", replying to $qWho: $qText")
                                }
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    if (quoted != null) {
                        val (qAuthor, qText) = quoted
                        val missing = qAuthor == null
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(bottom = 6.dp)
                                .background(Color.Black.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.width(3.dp).height(24.dp).background(if (missing) iconMuted else iconBright, RoundedCornerShape(2.dp)))
                            Column(Modifier.weight(1f)) {
                                if (qAuthor != null) {
                                    Text(qAuthor, color = iconBright, fontSize = 12.sp, fontWeight = FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(
                                    qText.replace('\n', ' '),
                                    color = iconMuted,
                                    fontSize = 13.sp,
                                    fontStyle = if (missing) FontStyle.Italic else FontStyle.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    Text(
                        message.text,
                        color = ink,
                        fontFamily = bodyFont,
                        fontSize = 16.sp,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            val actionsContent: @Composable (Modifier, Boolean) -> Unit = { sizeMod, scrollable ->
                Column(
                    Modifier.width(menuWidth)
                        .then(sizeMod)
                        .clip(RoundedCornerShape(18.dp))
                        .background(surfaceRaised)
                        .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                ) {
                    MenuAction("reply", actionHeight, icon = { ReplyIcon(size = 20.dp) }) { onReply(); onDismiss() }
                    MenuAction("copy", actionHeight, icon = { CopyIcon(size = 20.dp) }) { onCopy(); onDismiss() }
                    if (putOnListLabel != null && onPutOnList != null) {
                        MenuAction(putOnListLabel, actionHeight, icon = { PaperListIcon(size = 20.dp, color = iconBright) }) {
                            onPutOnList()
                            onDismiss()
                        }
                    }
                    if (canEdit) {
                        MenuAction(editLabel, actionHeight, icon = { EditIcon(size = 20.dp) }) { onEdit(); onDismiss() }
                    }
                    if (canDelete) {
                        HorizontalDivider(thickness = 1.dp, color = Color.White.copy(alpha = 0.12f))
                        MenuAction("delete", actionHeight, color = notice, icon = { DeleteIcon(size = 20.dp, color = notice) }) {
                            onDelete()
                            onDismiss()
                        }
                    }
                }
            }

            val gapPx = with(density) { 8.dp.roundToPx() }
            val minBubblePx = with(density) { 56.dp.roundToPx() }

            SubcomposeLayout(Modifier.fillMaxSize()) { constraints ->
                val maxH = minOf(constraints.maxHeight, free)
                val loose = constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Int.MAX_VALUE)

                val emojiP = subcompose("emoji", emojiContent).first().measure(constraints.copy(minWidth = 0, minHeight = 0))
                val bubbleNatP = subcompose("bubbleNat") { bubbleContent(Modifier) }.first().measure(loose)
                val actionsNatP = subcompose("actionsNat") { actionsContent(Modifier, false) }.first().measure(loose)

                val emojiH = emojiP.height
                val totalGaps = gapPx * 2
                val needsShrink = emojiH + bubbleNatP.height + actionsNatP.height + totalGaps > maxH

                val bubbleP = if (needsShrink) {
                    val allowed = (maxH - emojiH - actionsNatP.height - totalGaps).coerceAtLeast(minOf(minBubblePx, bubbleNatP.height))
                    val fitted = minOf(bubbleNatP.height, allowed)
                    subcompose("bubbleFit") { bubbleContent(Modifier.heightIn(max = with(density) { fitted.toDp() })) }
                        .first().measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = fitted))
                } else {
                    bubbleNatP
                }

                val actionsP = if (emojiH + bubbleP.height + actionsNatP.height + totalGaps > maxH) {
                    val allowed = (maxH - emojiH - bubbleP.height - totalGaps).coerceAtLeast(0)
                    subcompose("actionsFit") { actionsContent(Modifier.heightIn(max = with(density) { allowed.toDp() }), true) }
                        .first().measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = allowed))
                } else {
                    actionsNatP
                }

                val totalH = emojiH + gapPx + bubbleP.height + gapPx + actionsP.height
                val desiredTop = if (anchorBounds != null) {
                    (anchorBounds.top.roundToInt() - topInsetPx) - gapPx - emojiH
                } else {
                    (maxH - totalH) / 2
                }
                val topY = desiredTop.coerceIn(0, (maxH - totalH).coerceAtLeast(0))

                layout(constraints.maxWidth, constraints.maxHeight) {
                    val emojiX = if (mine) (constraints.maxWidth - emojiP.width).coerceAtLeast(0) else 0
                    val bubbleX = if (mine) (constraints.maxWidth - bubbleP.width).coerceAtLeast(0) else 0
                    val actionsX = if (mine) (constraints.maxWidth - actionsP.width).coerceAtLeast(0) else 0

                    emojiP.placeRelative(emojiX, topY)
                    bubbleP.placeRelative(bubbleX, topY + emojiH + gapPx)
                    actionsP.placeRelative(actionsX, topY + emojiH + gapPx + bubbleP.height + gapPx)
                }
            }
        }
    }
}

@Composable
private fun MenuAction(
    label: String,
    height: Dp,
    color: Color = iconBright,
    icon: @Composable () -> Unit,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = height)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        icon()
        Text(
            label,
            Modifier.weight(1f),
            color = color,
            fontFamily = bodyFont,
            fontSize = 15.sp,
            fontWeight = FontWeight.Normal
        )
    }
}
