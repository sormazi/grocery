package app.grocerylist.local

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val quickReactions = listOf("👍", "❤️", "😂", "😮", "🙏", "👎")

/**
 * Press-and-hold menu for a conversation message. Reuses [AppDialog] and [Motion.kt].
 * Never says "deleted for everyone" or "erased" (RFC 005 §7); destructive delete uses undo instead of a confirm dialog.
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
    onPutOnList: (() -> Unit)? = null
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(authorName.ifBlank { "message" }) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    message.text,
                    color = muted,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    quickReactions.chunked(3).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            row.forEach { emoji ->
                                val picked = myReaction == emoji
                                Box(
                                    Modifier.weight(1f)
                                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                        .border(
                                            width = if (picked) 2.dp else 1.dp,
                                            color = if (picked) notice else Color(0xFF5A5A5A),
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .clickable(role = Role.Button) {
                                            onReact(if (picked) "" else emoji)
                                            onDismiss()
                                        }
                                        .semantics {
                                            selected = picked
                                            contentDescription = if (picked) "remove reaction $emoji" else "react with $emoji"
                                            if (picked) stateDescription = "selected"
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(emoji, fontSize = 18.sp)
                                }
                            }
                        }
                    }
                }
                Column(Modifier.fillMaxWidth()) {
                    MenuAction("> reply") { onReply(); onDismiss() }
                    MenuAction("> copy") { onCopy(); onDismiss() }
                    if (putOnListLabel != null && onPutOnList != null) {
                        MenuAction("> $putOnListLabel") { onPutOnList(); onDismiss() }
                    }
                    if (canEdit) {
                        MenuAction("> edit") { onEdit(); onDismiss() }
                    }
                    if (canDelete) {
                        MenuAction("> delete", color = muted) { onDelete(); onDismiss() }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("close") } }
    )
}

@Composable
private fun MenuAction(label: String, color: Color = ink, onClick: () -> Unit) =
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(label, Modifier.fillMaxWidth(), color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
