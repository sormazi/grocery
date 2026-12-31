package app.grocerylist.local

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Multi-line message composer for shared conversation lists (behind [BuildConfig.CONVERSATION]).
 * Grows from 1 to 5 lines, keeps exact typed words, capitals, line breaks, emoji, and paste,
 * and shows compact reply / edit banners using [Motion.kt]. No sounds or haptics.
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
    focusRequester: FocusRequester? = null,
    onDictate: (() -> Unit)? = null,
    sendingVoice: Boolean = false,
    recordingVoice: Boolean = false
) {
    val canSend = normalized(typed(value)).isNotEmpty()
    val banner: Pair<String, String>? = when {
        editing -> "editing message" to ""
        replyingTo != null -> "replying to ${replyAuthor?.ifBlank { "member" } ?: "message"}" to replyingTo
        else -> null
    }
    val cancelBanner = if (editing) onCancelEdit else onCancelReply
    val cancelLabel = if (editing) "cancel edit" else "cancel reply"

    Column(modifier.fillMaxWidth()) {
        Appearing(banner) { (title, quote) ->
            Row(
                Modifier.fillMaxWidth()
                    .padding(top = 8.dp)
                    .background(Color(0xFF161616), RoundedCornerShape(8.dp))
                    .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(Modifier.width(3.dp).height(28.dp).background(notice, RoundedCornerShape(2.dp)))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        color = notice,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (quote.isNotEmpty()) {
                        Text(
                            quote.replace('\n', ' '),
                            color = muted,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (cancelBanner != null) {
                    IconButton(
                        onClick = cancelBanner,
                        modifier = Modifier.semantics { contentDescription = cancelLabel }
                    ) { Text("×", fontSize = 20.sp, color = ink) }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth()
                .padding(top = 12.dp)
                .background(Color.White.copy(alpha = 0.07f), RoundedCornerShape(8.dp)),
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                ">",
                Modifier.padding(start = 8.dp, bottom = 16.dp),
                fontFamily = mono,
                color = if (canSend) notice else ink
            )
            TextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.weight(1f)
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                    .onFocusChanged { onFocusChange(it.isFocused) },
                placeholder = { Text(if (editing) "edit message" else "message", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                minLines = 1,
                maxLines = 5,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Default
                ),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                )
            )
            TextButton(
                onClick = onSend,
                enabled = canSend,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).padding(bottom = 4.dp).semantics {
                    contentDescription = if (editing) "save edit" else "send"
                }
            ) {
                Text(
                    if (editing) "save" else "send",
                    color = if (canSend) notice else muted,
                    maxLines = 1
                )
            }
            if (onDictate != null && !editing) {
                TextButton(
                    onClick = onDictate,
                    enabled = !sendingVoice,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).padding(bottom = 4.dp).semantics {
                        contentDescription = if (sendingVoice) "Adding what you said"
                        else if (!recordingVoice) "Dictate items"
                        else "Stop recording"
                    }
                ) {
                    Text(if (sendingVoice) "…" else if (!recordingVoice) "mic" else "stop", maxLines = 1)
                }
            }
        }
    }
}
