package app.grocerylist.local

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.AutofillNode
import androidx.compose.ui.autofill.AutofillType
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalAutofill
import androidx.compose.ui.platform.LocalAutofillTree
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.delay

@Composable
internal fun Note(text: String, quiet: Boolean = false) =
    Text(text, color = if (quiet) muted else ink, style = MaterialTheme.typography.bodyMedium)

/** Progress, results and errors. Screen readers say it when it changes. */
@Composable
internal fun StatusNote(text: String) =
    Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)

/** Lets a password manager or the keyboard fill a field in. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.autofill(type: AutofillType, fill: (String) -> Unit): Modifier {
    val latest by rememberUpdatedState(fill)
    val node = remember { AutofillNode(listOf(type)) { latest(it) } }
    val tree = LocalAutofillTree.current
    val service = LocalAutofill.current
    SideEffect { tree += node }
    DisposableEffect(node) { onDispose { tree.children.remove(node.id) } }
    return onGloballyPositioned { node.boundingBox = it.boundsInWindow() }.onFocusChanged {
        if (node.boundingBox != null) if (it.isFocused) service?.requestAutofillForNode(node) else service?.cancelAutofillForNode(node)
    }
}

/** Supabase sends 6 to 8 digits, whatever the project is set to. The app must take all of them. */
private const val LONGEST_CODE = 8
private const val RESEND_MS = 60_000L

/** Digits only, unless it is the sign-in link some emails have instead of a code. */
internal fun cleanCode(value: String): String = value.trim().let { text ->
    if (text.startsWith("https://")) text.take(4096)
    else text.filter { it in '0'..'9' }.take(LONGEST_CODE)
}

/**
 * True once [code] can be sent without a tap. A typed code waits for the longest one, because submitting too early
 * would use up an attempt; shorter ones go with the button. A paste is always the whole code.
 */
internal fun codeComplete(code: String, before: String): Boolean {
    val pasted = code.length - before.length > 1
    return when {
        code.startsWith("https://") -> pasted
        else -> code.length == LONGEST_CODE || pasted && code.length >= 6
    }
}

/**
 * Email, then the code from that email. [reason] says why, before the first step. With [backup], signing in also turns
 * on the daily backup: what it saves is said here, before anything is sent, and it can be switched off here.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun SignInForm(household: Household, reason: String = "", backup: CloudModel? = null, join: Boolean = false) {
    var email by rememberSaveable { mutableStateOf(household.codeEmail) }
    var emailLeft by rememberSaveable { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var sentAt by rememberSaveable { mutableLongStateOf(0) }
    var entering by rememberSaveable { mutableStateOf(false) }
    var help by rememberSaveable { mutableStateOf(false) }
    var sending by rememberSaveable { mutableStateOf(false) }
    // One tap where Google can confirm the address. The code by email is always there for everyone else.
    var typing by rememberSaveable { mutableStateOf(!BuildConfig.GMAIL_SIGN_IN || household.emailSent) }
    LaunchedEffect(household.message) { if (household.message == GMAIL_FAILED) typing = true }
    var left by remember { mutableIntStateOf(0) }
    val emailValid = remember(email) { emailLooksValid(email) }
    val emailWrong = emailLeft && email.isNotBlank() && !emailValid
    val busy = household.busy
    LaunchedEffect(household.codeSentAt) {
        if (household.codeSentAt > sentAt) { sentAt = household.codeSentAt; code = ""; entering = true }
    }
    LaunchedEffect(sentAt) {
        do {
            left = ((sentAt + RESEND_MS - System.currentTimeMillis() + 999) / 1000).toInt().coerceIn(0, 60)
            delay(1_000)
        } while (left > 0)
    }
    fun send() { emailLeft = true; if (emailValid && !busy) { sending = true; household.run("otp", null, email.trim()) } }
    fun verify() { if (emailValid && code.isNotEmpty() && !busy) { sending = false; household.run("verify", code, email.trim()) } }
    val error = household.message.takeIf { !busy && it.isNotBlank() && it != OTP_SENT_MESSAGE && it != SIGN_IN_TO_JOIN }

    @Composable fun backupChoice() {
        if (backup?.configured == true) {
            Toggle("daily backup", backup.daily, !busy) { backup.chooseDaily(!backup.daily) }
            if (backup.daily) Note(DISCLOSURE, quiet = true)
        }
    }

    if (!entering && !typing) {
        // A button that says what for needs no line above it that says the same.
        if (reason.isNotEmpty() && !join) Note(reason)
        error?.let { StatusNote(friendlyMessage(it)) }
        backupChoice()
        NoticeButton(if (busy) "signing in…" else if (join) "join with gmail" else "use my gmail", !busy, Modifier.fillMaxWidth(), household::gmail)
        Note("android asks before it shares your address.", quiet = true)
        TextButton(enabled = !busy, onClick = { typing = true; household.message = "" }) { Text("> use another email") }
        return
    }
    if (!entering) {
        if (reason.isNotEmpty()) Note(reason)
        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            // Nobody is told their address is wrong while they are still typing it.
            modifier = Modifier.fillMaxWidth().autofill(AutofillType.EmailAddress) { email = it }
                .onFocusChanged { if (it.isFocused) emailLeft = false else if (email.isNotBlank()) emailLeft = true },
            label = { Text("email") },
            singleLine = true,
            isError = emailWrong,
            supportingText = if (emailWrong) ({ Text("use a full address, like name@example.com") }) else null,
            readOnly = busy,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { send() })
        )
        error?.let { StatusNote(friendlyMessage(it)) }
        backupChoice()
        NoticeButton(if (busy) "sending…" else "send code", emailValid && !busy, Modifier.fillMaxWidth(), ::send)
        if (emailValid) TextButton(enabled = !busy, onClick = { entering = true }) { Text("> have a code") }
        if (BuildConfig.GMAIL_SIGN_IN) TextButton(enabled = !busy, onClick = { typing = false; household.message = "" }) { Text("> use my gmail") }
        return
    }
    StatusNote(if (sentAt > 0) "code sent to ${email.trim()}" else "code for ${email.trim()}")
    fun enter(value: String) {
        val before = code
        code = cleanCode(value)
        if (code != before && codeComplete(code, before)) verify()
    }
    OutlinedTextField(
        value = code,
        onValueChange = ::enter,
        modifier = Modifier.fillMaxWidth().autofill(AutofillType.SmsOtpCode, ::enter),
        label = { Text("code") },
        singleLine = true,
        readOnly = busy,
        isError = error != null,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { verify() })
    )
    error?.let { StatusNote(friendlyMessage(it)) }
    NoticeButton(if (busy && !sending) "signing in…" else "sign in", code.length >= 6 && !busy, Modifier.fillMaxWidth(), ::verify)
    TextButton(enabled = left == 0 && !busy, onClick = ::send) {
        Text(if (busy && sending) "sending…" else if (left > 0) "resend in ${left}s" else if (sentAt > 0) "> resend" else "> send code")
    }
    TextButton(enabled = !busy, onClick = { entering = false; code = ""; household.message = "" }) { Text("> change email") }
    Fold("no code?", help) { help = !help }
    if (help) Note("check spam. if the email has a link instead, copy it and paste it above.", quiet = true)
}
