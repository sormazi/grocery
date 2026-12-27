package app.grocerylist.local

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date

@Composable
internal fun Note(text: String, quiet: Boolean = false) =
    Text(text, color = if (quiet) muted else ink, style = MaterialTheme.typography.bodyMedium)

/** Progress, results and errors. Screen readers say it when it changes. */
@Composable
internal fun StatusNote(text: String) =
    Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)

private fun date(time: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time)).lowercase()

/** Email, then the code from that email. [run] is [Household.run] or something that wraps it. */
@Composable
internal fun SignInForm(household: Household, lastAction: String, run: (command: String, argument: String?, email: String) -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var emailLeft by rememberSaveable { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var showCodeEntry by rememberSaveable { mutableStateOf(false) }
    val emailValid = remember(email) { emailLooksValid(email) }
    val emailWrong = emailLeft && email.isNotBlank() && !emailValid
    val busy = household.busy
    LaunchedEffect(household.emailSent) { if (household.emailSent) showCodeEntry = true }
    fun sendCode() { emailLeft = true; if (emailValid && !busy) run("otp", null, email.trim()) }
    fun verifyCode() { if (emailValid && code.isNotBlank() && !busy) run("verify", code.trim(), email.trim()) }

    if (!household.emailSent) Note("we'll email you a one-time sign-in code. no password.")
    OutlinedTextField(
        value = email,
        onValueChange = { email = it },
        // Nobody is told their address is wrong while they are still typing it.
        modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) emailLeft = false else if (email.isNotBlank()) emailLeft = true },
        label = { Text("email") },
        singleLine = true,
        isError = emailWrong,
        supportingText = if (emailWrong) ({ Text("enter the whole address, like name@example.com") }) else null,
        enabled = !busy,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { sendCode() })
    )
    if (!showCodeEntry) {
        NoticeButton(if (busy && lastAction == "otp") "sending…" else "send code", emailValid && !busy, Modifier.fillMaxWidth(), ::sendCode)
        TextButton(enabled = !busy, onClick = { showCodeEntry = true }) { Text("> already have a code") }
        return
    }
    if (household.emailSent) StatusNote("code sent. it can take a minute, and it may be in your spam folder.")
    OutlinedTextField(
        value = code,
        onValueChange = { code = it.trim().take(4096) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("code from the email") },
        singleLine = true,
        enabled = !busy,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { verifyCode() })
    )
    NoticeButton(if (busy && lastAction == "verify") "signing in…" else "sign in", emailValid && code.isNotBlank() && !busy,
        Modifier.fillMaxWidth(), ::verifyCode)
    TextButton(enabled = emailValid && !busy, onClick = ::sendCode) {
        Text(if (busy && lastAction == "otp") "sending…" else if (household.emailSent) "> send a new code" else "> send me a code")
    }
}

/** Shown above the backup file. During [setup] it keeps to what a new phone needs. */
@Composable
internal fun CloudPanel(app: GroceryActivity, setup: Boolean = false) {
    val cloud = app.cloud
    val household = app.household
    if (!cloud.configured) return
    var lastAction by rememberSaveable { mutableStateOf("") }
    val idle = cloud.busy.isEmpty() && app.backup.busy.isEmpty() && cloud.undoable.isEmpty()
    // The session is stored before the account status arrives, so wait for that to finish.
    LaunchedEffect(cloud.wanted, household.uid, household.busy) {
        if (cloud.wanted && household.uid != null && !household.busy) cloud.begin(app.backup)
    }
    LaunchedEffect(Unit) { cloud.refresh() }
    val activity = LocalActivity.current
    DisposableEffect(cloud) { onDispose { if (activity?.isChangingConfigurations != true) cloud.settle() } }

    if (!setup) Text("online backup", Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 9.sp)
    if (cloud.busy.isNotEmpty()) StatusNote(cloud.busy)
    if (cloud.message.isNotEmpty()) StatusNote(friendlyMessage(cloud.message))
    when {
        cloud.on -> CloudOn(app, setup, idle)
        cloud.busy.isNotEmpty() -> {}
        cloud.deciding -> {
            Note("we found a backup from another phone. restoring only adds. nothing on this phone is replaced.")
            CopyList(app, idle, choose = true)
            TextButton(enabled = idle, onClick = { cloud.turnOn(null) }) { Text("skip and back up this phone") }
            Note("skipping keeps the other phone's backup online.", quiet = true)
        }
        cloud.wanted && household.uid == null -> {
            if (!household.emailSent) Disclosure()
            SignInForm(household, lastAction) { command, argument, email -> lastAction = command; household.run(command, argument, email) }
            if (!household.busy && household.message.isNotBlank() && household.message != OTP_SENT_MESSAGE) StatusNote(friendlyMessage(household.message))
            if (!setup) TextButton(enabled = !household.busy, onClick = { cloud.wanted = false }) { Text("cancel") }
        }
        cloud.wanted -> StatusNote("signing in…")
        else -> {
            Disclosure()
            NoticeButton("back up or restore with email", idle, Modifier.fillMaxWidth()) { cloud.wanted = true }
        }
    }
}

@Composable
private fun Disclosure() {
    Note("sign in with the same email on a new phone to get everything back.")
    Note("saved on our server: your personal list, home items, history, and saved stores with their locations.")
    Note("the people who run grocery could open a backup unless you add a recovery phrase.")
}

/** With [choose], the newest copy is the suggested one. */
@Composable
private fun CopyList(app: GroceryActivity, idle: Boolean, choose: Boolean = false) {
    app.cloud.copies.forEachIndexed { index, copy ->
        val open = { app.cloud.open(copy, app.backup) }
        if (choose && index == 0) NoticeButton("restore ${date(copy.at)}", idle, Modifier.fillMaxWidth(), open)
        else TextButton(enabled = idle, onClick = open) { Text("> restore ${date(copy.at)}") }
    }
}

@Composable
private fun CloudOn(app: GroceryActivity, setup: Boolean, idle: Boolean) {
    val cloud = app.cloud
    var editPhrase by rememberSaveable { mutableStateOf(false) }
    // Never saved with the screen state, which Android writes to disk.
    var phrase by remember { mutableStateOf("") }
    val phraseReady = idle && Archive.clean(phrase).length >= Archive.MIN_PHRASE
    fun lock() {
        if (!phraseReady) return
        cloud.setPhrase(phrase)
        phrase = ""
        editPhrase = false
    }
    Note(if (cloud.last == 0L) "on · nothing saved online yet" else "on · last saved ${date(cloud.last)}")
    if (cloud.problem.isNotEmpty()) {
        StatusNote("the last backup didn't go through: ${friendlyMessage(cloud.problem)}")
        OutlineButton("try again", idle, onClick = cloud::save)
    }
    if (setup) return Note("grocery saves by itself from now on. you can add a recovery phrase or turn this off in settings.")

    Note(if (cloud.locked) "locked with your recovery phrase. without it nobody can open the backup, and we can't recover it."
        else "not locked. the people who run grocery could open it.")
    if (editPhrase) {
        Note("use ${Archive.MIN_PHRASE} or more characters and write it down away from this phone. you'll need it on a new phone. " +
            "this phone's backup replaces the copies already online.")
        OutlinedTextField(phrase, { phrase = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("new recovery phrase") },
            singleLine = true, enabled = idle,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { lock() }))
        TextButton(enabled = idle, onClick = { phrase = Archive.suggestPhrase() }) { Text("> suggest one") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NoticeButton("lock online backup", phraseReady, onClick = ::lock)
            OutlineButton("cancel") { editPhrase = false; phrase = "" }
        }
        return
    }
    TextButton(enabled = idle, onClick = { editPhrase = true; phrase = "" }) { Text(if (cloud.locked) "> change phrase" else "> add a recovery phrase") }
    if (cloud.copies.isEmpty()) TextButton(enabled = idle, onClick = cloud::browse) { Text("> restore an older copy") }
    else CopyList(app, idle)
    Spacer(Modifier.height(8.dp))
    // Undo takes the place of the button that was just tapped.
    if (cloud.undoable.isNotEmpty()) {
        StatusNote(cloud.undoable)
        OutlineButton("undo", onClick = cloud::undo)
    } else {
        if (cloud.locked) QuietButton("remove phrase", idle, cloud::removePhraseSoon)
        QuietButton("turn off and delete online copies", idle, cloud::turnOffSoon)
    }
    Note("signing out stops saving from this phone but keeps the online copies.", quiet = true)
}

/** For actions that take something away. Each of them offers undo. */
@Composable
private fun QuietButton(text: String, enabled: Boolean, onClick: () -> Unit) =
    TextButton(onClick, enabled = enabled, colors = ButtonDefaults.textButtonColors(contentColor = muted)) { Text(text) }

/** First open on a new phone, before the tour. Purchase sharing asks for its own permission on its own screen. */
@Composable
internal fun SetupScreen(app: GroceryActivity, modifier: Modifier = Modifier, done: (restored: Boolean) -> Unit) {
    var online by rememberSaveable { mutableStateOf(false) }
    val cloud = app.cloud
    if (online) {
        val back = { cloud.wanted = false; app.backup.cancel(); online = false }
        val finish = { done(app.backup.restored > 0) }
        val title = when {
            cloud.on -> "backup is on"
            cloud.deciding -> "2/2 · bring your things back"
            else -> "1/2 · sign in"
        }
        BackHandler { if (cloud.on) finish() else back() }
        BackupScreen(app.backup, modifier, title = title, files = false, online = { CloudPanel(app, setup = true) }, action = {
            if (cloud.on && cloud.busy.isEmpty()) {
                NoticeButton(if (app.backup.restored > 0) "go to my list" else "continue", modifier = Modifier.fillMaxWidth(), onClick = finish)
            }
        }) { if (cloud.on) finish() else back() }
        return
    }
    Column(modifier.fillMaxWidth().padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("welcome to grocery", Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 14.sp, lineHeight = 22.sp)
            Note("used grocery before? your email brings your list, home items and history back.")
            Note("new here? your email keeps a backup in case you lose this phone. you can also add it later in settings.")
        }
        NoticeButton("back up or restore with email", modifier = Modifier.fillMaxWidth()) { online = true; cloud.wanted = true }
        TextButton(onClick = { done(false) }, Modifier.fillMaxWidth()) { Text("start without an account") }
    }
}
