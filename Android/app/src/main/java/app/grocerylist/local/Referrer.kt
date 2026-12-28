package app.grocerylist.local

import android.content.Context
import com.android.installreferrer.api.InstallReferrerClient
import com.android.installreferrer.api.InstallReferrerStateListener

/** The invite page sends people to Play with "invite=code". Play hands that text to the app after the install. */
internal fun referredInvite(referrer: String?): String? = referrer?.split('&')
    ?.firstOrNull { it.startsWith("invite=") }?.let { inviteCode(it.removePrefix("invite=")) }

/** Looks once per install, and never after an update. True when it is looking; then [found] runs once, null for no invite. */
internal fun findReferredInvite(context: Context, found: (String?) -> Unit): Boolean {
    val prefs = context.getSharedPreferences("house", 0)
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    if (info.firstInstallTime != info.lastUpdateTime || prefs.getLong("referrerRead", -1) == info.firstInstallTime) return false
    val read = { prefs.edit().putLong("referrerRead", info.firstInstallTime).apply() }
    val client = InstallReferrerClient.newBuilder(context.applicationContext).build()
    var told = false
    val tell = { code: String? -> if (!told) { told = true; found(code) } }
    return runCatching {
        client.startConnection(object : InstallReferrerStateListener {
            override fun onInstallReferrerSetupFinished(code: Int) {
                when (code) {
                    InstallReferrerClient.InstallReferrerResponse.OK -> {
                        val answer = runCatching { client.installReferrer.installReferrer }
                        if (answer.isSuccess) read()
                        tell(referredInvite(answer.getOrNull()))
                    }
                    // Play is missing or too old, so asking again will not help.
                    InstallReferrerClient.InstallReferrerResponse.FEATURE_NOT_SUPPORTED -> read()
                }
                tell(null)
                runCatching { client.endConnection() }
            }
            override fun onInstallReferrerServiceDisconnected() = tell(null)
        })
    }.isSuccess
}
