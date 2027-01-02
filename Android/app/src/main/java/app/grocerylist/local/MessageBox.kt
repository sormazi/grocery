package app.grocerylist.local

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Multi-line message composer for shared conversation lists (behind [BuildConfig.CONVERSATION]).
 * 48 dp high, radius 24, #1C1C1C, no ">" and no mic. Reply/edit quote sits inside the same box
 * with a 48 dp close target. Coral 36 dp send/save circle appears only when there is text.
 */
@Composable
internal fun MessageBox(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    replyingTo: String? = null,
    replyAuthor: String? = null,
    onCancelReply: (() -> Unit)? = null,
    editing: Boolean = false,
    onCancelEdit: (() -> Unit)? = null,
    onFocusChange: (Boolean) -> Unit = {},
    focusRequester: FocusRequester? = null
) {
    val canSend = normalized(typed(value)).isNotEmpty()
    val banner: Pair<String, String>? = when {
        editing -> "editing message" to ""
        replyingTo != null -> "replying to ${replyAuthor?.ifBlank { "member" } ?: "message"}" to replyingTo
        else -> null
    }
    val cancelBanner = if (editing) onCancelEdit else onCancelReply
    val cancelLabel = if (editing) "cancel edit" else "cancel reply"

    Column(
        modifier.fillMaxWidth()
            .padding(top = 8.dp)
            .background(Color(0xFF1C1C1C), RoundedCornerShape(24.dp))
    ) {
        Appearing(banner) { (title, quote) ->
            Row(
                Modifier.fillMaxWidth()
                    .padding(start = 10.dp, end = 4.dp, top = 8.dp)
                    .background(Color.Black.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
                    .padding(start = 8.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(Modifier.width(3.dp).height(24.dp).background(iconBright, RoundedCornerShape(2.dp)))
                if (LocalDensity.current.fontScale >= 1.3f) {
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            title,
                            color = iconBright,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (quote.isNotEmpty()) {
                            Text(
                                quote.replace('\n', ' '),
                                Modifier.weight(1f),
                                color = iconMuted,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    Column(Modifier.weight(1f)) {
                        Text(
                            title,
                            color = iconBright,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (quote.isNotEmpty()) {
                            Text(
                                quote.replace('\n', ' '),
                                color = iconMuted,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (cancelBanner != null) {
                    Box(
                        Modifier.size(48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = cancelBanner)
                            .semantics { contentDescription = cancelLabel },
                        contentAlignment = Alignment.Center
                    ) {
                        CloseIcon(size = 18.dp, color = iconBright)
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).padding(vertical = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        if (editing) "edit message" else "message",
                        color = iconMuted,
                        fontFamily = bodyFont,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth()
                        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                        .onFocusChanged { onFocusChange(it.isFocused) },
                    textStyle = TextStyle(fontFamily = bodyFont, fontSize = 16.sp, color = ink, lineHeight = 22.sp),
                    cursorBrush = SolidColor(notice),
                    minLines = 1,
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Default
                    )
                )
            }
            if (canSend) {
                Box(
                    Modifier.size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onSend)
                        .semantics {
                            contentDescription = if (editing) "save edit" else "send"
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.size(36.dp).background(notice, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        if (editing) SaveTickIcon(size = 20.dp, color = Color.Black)
                        else SendIcon(size = 20.dp, color = Color.Black)
                    }
                }
            }
        }
    }
}
