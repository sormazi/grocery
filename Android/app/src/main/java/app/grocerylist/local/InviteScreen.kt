package app.grocerylist.local

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What an invite opens. [list] is only set for someone who is already on it. */
internal data class InviteCard(val name: String, val from: String, val people: Int, val left: Int, val list: String?)

internal enum class InviteState { Loading, Ready, Ended, Offline }

private const val NAME = "inviteName"
private const val LONGEST_NAME = 24

/** The same rule as invite_from in supabase/invite/schema.sql. */
internal fun inviteNameFits(name: String) = name.trim().length <= LONGEST_NAME && name.none { it.isISOControl() || it in "/:@<>" }

/** What this person calls themselves on invites. Null until they were asked, empty when they left it out. */
internal var android.content.Context.inviteName: String?
    get() = getSharedPreferences("grocery_ui", 0).getString(NAME, null)
    set(value) = getSharedPreferences("grocery_ui", 0).edit().putString(NAME, value).apply()

/** An invite, before anything else the app asks. Signing in is part of it, and joining follows by itself. */
@Composable
internal fun InviteScreen(app: GroceryActivity, onLater: () -> Unit) {
    val household = app.household
    val code = household.invite
    val card = household.card
    val state = household.cardState
    var signingIn by rememberSaveable { mutableStateOf(household.uid == null) }
    LaunchedEffect(code) { household.look() }
    LaunchedEffect(household.uid, household.busy, state) {
        if (household.uid == null) signingIn = true
        else if (!household.busy && state != InviteState.Ended && household.configured) {
            val join = signingIn
            signingIn = false
            if (join) household.acceptInvite(code)
        }
    }
    BackHandler(onBack = onLater)
    Column(Modifier.pageFrame()) {
        val ended = state == InviteState.Ended
        // Signing in sits low, within reach of a thumb, and scrolls when there is no room.
        BoxWithConstraints(Modifier.weight(1f)) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(top = 24.dp, bottom = 8.dp).arrive(0),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.semantics(mergeDescendants = true) { heading() }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!ended) Note(if (card?.from.isNullOrEmpty()) "you're invited to" else "${card?.from} invited you to", quiet = true)
                        Text(if (ended) "link ended" else card?.name ?: "a shared list", fontFamily = titleFont, fontSize = 24.sp, lineHeight = 30.sp, style = TextStyle(lineBreak = LineBreak.Heading))
                        if (card != null) Note(listOfNotNull("${card.people} people".takeIf { card.people > 1 }, "${card.left} left to get").joinToString(" · "), quiet = true)
                        else if (state == InviteState.Loading && household.configured) Note("loading…", quiet = true)
                    }
                    if (!household.configured) Note("sharing isn't available in this version.")
                    else if (ended) StatusNote("it was turned off or replaced. ask for a new one.")
                    else {
                        if (state == InviteState.Offline) StatusNote("can't load the invite. check your connection.")
                        Note("$SERVER_READS members can't see your personal list.")
                        if (household.uid != null && !household.busy && household.message.isNotBlank() && household.message != SIGN_IN_TO_JOIN)
                            StatusNote(friendlyMessage(household.message))
                    }
                }
                if (household.configured && !ended && household.uid == null)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { SignInForm(household, "sign in to join.", app.cloud, join = true) }
            }
        }
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp).arrive(1), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val usable = household.configured && !ended
            if (!usable) NoticeButton("ok", true, Modifier.fillMaxWidth()) { household.dismissInvite(); onLater() }
            else {
                if (state == InviteState.Offline) OutlineButton("try again", !household.busy, Modifier.fillMaxWidth()) { household.look() }
                if (household.uid != null)
                    NoticeButton(if (household.busy) "joining…" else "join", !household.busy, Modifier.fillMaxWidth()) { household.acceptInvite(code) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onLater, Modifier.heightIn(min = 48.dp), enabled = !household.busy) { Text("not now") }
                    TextButton({ household.dismissInvite(); onLater() }, Modifier.heightIn(min = 48.dp), enabled = !household.busy) { Text("decline", color = muted) }
                }
            }
        }
    }
}

/** Asked with the first invite, and changed from the same place. */
@Composable
internal fun InviteNameDialog(current: String?, sending: Boolean, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current.orEmpty()) }
    val fits = inviteNameFits(name)
    fun done() { if (fits && name.isNotBlank()) onDone(name.trim()) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("your name") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("anyone with the link sees it, and the list name. so does the chat app you send it with.")
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("name") }, singleLine = true, isError = !fits,
                    supportingText = if (!fits) ({ Text("up to $LONGEST_NAME letters, without / : @ < >") }) else null,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { done() })
                )
            }
        },
        confirmButton = { TextButton(::done, enabled = fits && name.isNotBlank()) { Text(if (sending) "invite" else "save") } },
        dismissButton = { TextButton({ onDone("") }) { Text("no name", color = muted) } }
    )
}
