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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

private fun date(time: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time)).lowercase()

/** Email, then the code from that email. [run] is [Household.run] or something that wraps it. */
@Composable
internal fun SignInForm(household: Household, lastAction: String, run: (command: String, argument: String?, email: String) -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var showCodeEntry by rememberSaveable { mutableStateOf(false) }
    val emailValid = remember(email) { emailLooksValid(email) }
    val busy = household.busy
    LaunchedEffect(household.emailSent) { if (household.emailSent) showCodeEntry = true }
    fun sendCode() { if (emailValid && !busy) run("otp", null, email.trim()) }
    fun verifyCode() { if (emailValid && code.isNotBlank() && !busy) run("verify", code.trim(), email.trim()) }

    Note("we'll email you a one-time sign-in code.")
    OutlinedTextField(
        value = email,
        onValueChange = { email = it },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "email address" },
        label = { Text("email") },
        singleLine = true,
        isError = email.isNotBlank() && !emailValid,
        enabled = !busy,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { sendCode() })
    )
    if (email.isNotBlank() && !emailValid) Note("enter a valid email address")
    TextButton(enabled = emailValid && !busy, onClick = ::sendCode) {
        Text(
            when {
                busy && lastAction == "otp" -> "sending…"
                household.emailSent -> "> resend code"
                else -> "> send code"
            }
        )
    }
    if (household.emailSent) Note("check your email for a sign-in code.")
    if (!showCodeEntry && !household.emailSent) {
        TextButton(enabled = !busy, onClick = { showCodeEntry = true }) { Text("> already have a code") }
    } else {
        OutlinedTextField(
            value = code,
            visualTransformation = PasswordVisualTransformation(),
            onValueChange = { code = it.trim().take(4096) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("email code") },
            singleLine = true,
            enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { verifyCode() })
        )
        TextButton(enabled = emailValid && code.isNotBlank() && !busy, onClick = ::verifyCode) {
            Text(if (busy && lastAction == "verify") "signing in…" else "> sign in")
        }
    }
}

/** Shown above the backup file. During [setup] it keeps to what a new phone needs. */
@Composable
internal fun CloudPanel(app: GroceryActivity, setup: Boolean = false) {
    val cloud = app.cloud
    val household = app.household
    if (!cloud.configured) return
    var lastAction by rememberSaveable { mutableStateOf("") }
    val idle = cloud.busy.isEmpty() && app.backup.busy.isEmpty()
    // The session is stored before the account status arrives, so wait for that to finish.
    LaunchedEffect(cloud.wanted, household.uid, household.busy) {
        if (cloud.wanted && household.uid != null && !household.busy) cloud.begin(app.backup)
    }
    LaunchedEffect(Unit) { cloud.refresh() }

    if (!setup) Text("online backup", Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 9.sp)
    if (cloud.busy.isNotEmpty()) Note(cloud.busy)
    if (cloud.message.isNotEmpty()) Note(friendlyMessage(cloud.message))
    when {
        cloud.on -> CloudOn(app, setup, idle)
        cloud.deciding -> {
            Note("we found a backup from another phone. restoring only adds. nothing on this phone is replaced.")
            CopyList(app, idle)
            TextButton(enabled = idle, onClick = { cloud.turnOn(null) }) { Text("> skip and back up this phone") }
        }
        cloud.wanted && household.uid == null -> {
            Disclosure()
            SignInForm(household, lastAction) { command, argument, email -> lastAction = command; household.run(command, argument, email) }
            if (!household.busy && household.message.isNotBlank() && household.message != OTP_SENT_MESSAGE) Note(friendlyMessage(household.message))
            if (!setup) TextButton(enabled = !household.busy, onClick = { cloud.wanted = false }) { Text("cancel") }
        }
        else -> {
            Disclosure()
            TextButton(enabled = idle, onClick = { cloud.wanted = true }) { Text("> back up or restore with email") }
        }
    }
    if (!setup) HorizontalDivider()
}

@Composable
private fun Disclosure() = Note("saves your personal list, home items, history and saved stores with their locations on our server after you use grocery. " +
    "sign in with the same email on a new phone to get them back. the people who run grocery could open a backup unless you add a recovery phrase.")

@Composable
private fun CopyList(app: GroceryActivity, idle: Boolean) {
    for (copy in app.cloud.copies) TextButton(enabled = idle, onClick = { app.cloud.open(copy, app.backup) }) {
        Text("> restore ${date(copy.at)}")
    }
}

@Composable
private fun CloudOn(app: GroceryActivity, setup: Boolean, idle: Boolean) {
    val cloud = app.cloud
    var editPhrase by rememberSaveable { mutableStateOf(false) }
    var confirmOff by rememberSaveable { mutableStateOf(false) }
    // Never saved with the screen state, which Android writes to disk.
    var phrase by remember { mutableStateOf("") }
    Note(if (cloud.last == 0L) "on · nothing saved online yet" else "on · last saved ${date(cloud.last)}")
    if (cloud.problem.isNotEmpty()) Note("the last backup didn't go through: ${friendlyMessage(cloud.problem)}")
    if (setup) return Note("grocery saves by itself from now on. you can add a recovery phrase or turn this off in settings.")

    Note(if (cloud.locked) "locked with your recovery phrase. without it nobody can open the backup, and we can't recover it."
        else "not locked. the people who run grocery could open it.")
    Row {
        TextButton(enabled = idle, onClick = { editPhrase = !editPhrase; phrase = "" }) {
            Text(if (editPhrase) "cancel" else if (cloud.locked) "> change phrase" else "> add a phrase")
        }
        if (cloud.locked && !editPhrase) TextButton(enabled = idle, onClick = { cloud.setPhrase(null) }) { Text("remove phrase") }
    }
    if (editPhrase) {
        OutlinedTextField(phrase, { phrase = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("new recovery phrase") },
            singleLine = true, enabled = idle,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password))
        TextButton(enabled = idle, onClick = { phrase = Archive.suggestPhrase() }) { Text("> suggest one") }
        Note("use ${Archive.MIN_PHRASE} or more characters and write it down away from this phone. you'll need it on a new phone. " +
            "this phone's backup replaces the copies already online.")
        TextButton(enabled = idle && Archive.clean(phrase).length >= Archive.MIN_PHRASE, onClick = {
            cloud.setPhrase(phrase)
            phrase = ""
            editPhrase = false
        }) { Text("> lock online backup") }
    }
    if (cloud.copies.isEmpty()) TextButton(enabled = idle, onClick = cloud::browse) { Text("> restore an older copy") }
    else CopyList(app, idle)
    TextButton(enabled = idle, onClick = { if (confirmOff) cloud.turnOff(); confirmOff = !confirmOff }) {
        Text(if (confirmOff) "confirm · delete online copies" else "turn off and delete online copies")
    }
    Note("signing out stops saving from this phone but keeps the online copies.")
}

/** First open on a new phone, before the tour. Purchase sharing asks for its own permission on its own screen. */
@Composable
internal fun SetupScreen(app: GroceryActivity, modifier: Modifier = Modifier, done: (restored: Boolean) -> Unit) {
    var online by rememberSaveable { mutableStateOf(false) }
    val cloud = app.cloud
    if (online) {
        val back = { cloud.wanted = false; app.backup.cancel(); online = false }
        BackHandler { if (cloud.on) done(app.backup.restored > 0) else back() }
        BackupScreen(app.backup, modifier, files = false, online = {
            CloudPanel(app, setup = true)
            if (cloud.on && cloud.busy.isEmpty()) TextButton(onClick = { done(app.backup.restored > 0) }) { Text("> continue") }
        }) { if (cloud.on) done(app.backup.restored > 0) else back() }
        return
    }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("welcome to grocery", Modifier.semantics { heading() }, fontFamily = pixel, fontSize = 14.sp, lineHeight = 22.sp)
        Note("used grocery before? sign in with your email to bring your list, home items and history back.")
        Note("new here? you can keep a backup with your email, or just start. nothing needs an account.")
        TextButton(onClick = { online = true; cloud.wanted = true }) { Text("> back up or restore with email") }
        TextButton(onClick = { done(false) }) { Text("> start without an account") }
    }
}

/** One line for people who already had the app when online backup arrived. */
@Composable
internal fun BackupNotice(onShow: () -> Unit, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("new · back up your list with your email", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onShow) { Text("show") }
        TextButton(onClick = onDismiss) { Text("dismiss") }
    }
}
