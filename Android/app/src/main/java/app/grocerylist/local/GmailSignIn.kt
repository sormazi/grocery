package app.grocerylist.local

import android.os.CancellationSignal
import androidx.credentials.*
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import org.json.JSONArray
import org.json.JSONObject

internal const val GMAIL_FAILED = "gmail not confirmed"

/** Asks for the address and whether Google confirmed it, and nothing else. See supabase/functions/gmail. */
internal fun gmailRequest(nonce: String): String {
    val claims = JSONArray(listOf("email", "email_verified", "hd").map { JSONObject().put("path", JSONArray(listOf(it))) })
    val credential = JSONObject().put("id", "user_info_query").put("format", "dc+sd-jwt")
        .put("meta", JSONObject().put("vct_values", JSONArray(listOf("UserInfoCredential")))).put("claims", claims)
    val data = JSONObject().put("response_type", "vp_token").put("response_mode", "dc_api").put("nonce", nonce)
        .put("dcql_query", JSONObject().put("credentials", JSONArray(listOf(credential))))
    return JSONObject().put("requests", JSONArray(listOf(JSONObject().put("protocol", "openid4vp-v1-unsigned").put("data", data)))).toString()
}

/** Shows Android's own sheet. [done] gets Google's answer, null when the person closed the sheet, or the failure. */
@OptIn(ExperimentalDigitalCredentialApi::class)
internal fun askGmail(app: GroceryActivity, nonce: String, done: (Result<String?>) -> Unit) {
    runCatching {
        CredentialManager.create(app).getCredentialAsync(
            app, GetCredentialRequest(listOf(GetDigitalCredentialOption(gmailRequest(nonce)))), CancellationSignal(), app.mainExecutor,
            object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                override fun onResult(result: GetCredentialResponse) = done(runCatching { (result.credential as DigitalCredential).credentialJson })
                override fun onError(e: GetCredentialException) = done(if (e is GetCredentialCancellationException) Result.success(null) else Result.failure(e))
            }
        )
    }.onFailure { done(Result.failure(it)) }
}
