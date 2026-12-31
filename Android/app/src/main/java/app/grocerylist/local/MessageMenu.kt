package app.grocerylist.local

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal val quickReactions = listOf("👍", "❤️", "😂", "😮", "🙏", "👎")

/**
 * Anchored press-and-hold menu for a conversation message.
 * Keeps the message copy in place (nudging only enough to fit emoji row above + actions below),
 * dims the rest to black 72%, no title and no close row. Back or tap outside closes.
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
    anchorBounds: Rect? = null
) {
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val menuWidth: Dp = if (fontScale >= 1.3f) 288.dp else 216.dp
    val actionHeight: Dp = if (fontScale >= 1.3f) 56.dp else 48.dp
    val msgFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { msgFocus.requestFocus() } }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnBackPress = true)
    ) {
        BackHandler(onBack = onDismiss)
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(onClick = onDismiss)
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            val containerH = maxHeight
            val emojiH = 52.dp
            val gap = 8.dp
            val actionCount = 2 + (if (putOnListLabel != null && onPutOnList != null) 1 else 0) +
                (if (canEdit) 1 else 0) + (if (canDelete) 1 else 0)
            val estMenuH = actionHeight * actionCount + (if (canDelete) 1.dp else 0.dp)
            val maxBubbleH = (containerH - emojiH - estMenuH - gap * 2).coerceAtLeast(56.dp)

            val topMargin: Dp = if (anchorBounds != null) {
                val targetTop = with(density) { anchorBounds.top.toDp() } - emojiH - gap - 12.dp
                val maxTop = (containerH - emojiH - estMenuH - gap * 2 - 56.dp).coerceAtLeast(0.dp)
                targetTop.coerceIn(0.dp, maxTop)
            } else {
                ((containerH - emojiH - estMenuH - gap * 2 - 80.dp) / 2).coerceAtLeast(0.dp)
            }

            Column(
                Modifier.fillMaxWidth().padding(top = topMargin),
                horizontalAlignment = if (mine) Alignment.End else Alignment.Start
            ) {
                // Emoji row: 6 x 48x48 targets, 288 wide, 52 high, fully round, #2A2A2A.
                Row(
                    Modifier.height(emojiH)
                        .background(surfaceRaised, RoundedCornerShape(26.dp))
                        .padding(horizontal = 0.dp)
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

                Spacer(Modifier.height(gap))

                // Message copy kept in place; TalkBack starts here.
                Box(
                    Modifier.heightIn(min = 40.dp, max = maxBubbleH)
                        .background(if (mine) Color(0xFF333333) else Color(0xFF1C1C1C), RoundedCornerShape(18.dp))
                        .focusRequester(msgFocus)
                        .semantics {
                            contentDescription = "${authorName.ifBlank { "member" }}: ${message.text}"
                        }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        message.text,
                        color = ink,
                        fontFamily = mono,
                        fontSize = 16.sp,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.height(gap))

                // Actions card: 216 wide (288 at >= 1.3x), radius 18, #2A2A2A, icon 20 + word, scrollable if tall.
                Column(
                    Modifier.width(menuWidth)
                        .clip(RoundedCornerShape(18.dp))
                        .background(surfaceRaised)
                        .verticalScroll(rememberScrollState())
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
                        MenuAction("edit", actionHeight, icon = { EditIcon(size = 20.dp) }) { onEdit(); onDismiss() }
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
            fontFamily = mono,
            fontSize = 15.sp,
            fontWeight = FontWeight.Normal
        )
    }
}
