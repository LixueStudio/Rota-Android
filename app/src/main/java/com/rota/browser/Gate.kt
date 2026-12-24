package com.rota.browser

import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.PersistableBundle
import android.os.SystemClock
import android.provider.Settings

/** The phone's own lock (fingerprint, face, PIN, pattern) in front of saved passwords. */
object Gate {
    private const val OPEN_FOR = 60_000L
    private var until = 0L

    val open get() = SystemClock.elapsedRealtime() < until
    fun close() { until = 0 }
    fun locked(act: BrowserActivity) = act.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** Runs [then] after the person has unlocked. Without a screen lock on the phone nothing is shown. */
    fun ask(act: BrowserActivity, title: String, no: () -> Unit = {}, then: () -> Unit) {
        if (open) return then()
        if (!locked(act)) return noLock(act, no)
        val ok = {
            until = SystemClock.elapsedRealtime() + OPEN_FOR
            then()
        }
        if (Build.VERSION.SDK_INT >= 30) {
            BiometricPrompt.Builder(act).setTitle(title).setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL).build()
                .authenticate(CancellationSignal(), act.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) = ok()
                    override fun onAuthenticationError(code: Int, s: CharSequence?) = no()
                })
        } else {
            @Suppress("DEPRECATION")
            val i = act.getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent(title, null) ?: return noLock(act, no)
            act.forResult(i) { r, _ -> act.window.decorView.hideKeyboard(); if (r == android.app.Activity.RESULT_OK) ok() else no() }
        }
    }

    /**
     * For payment cards: asks every single time, says where the number is about to go, and only takes what the
     * phone's security chip accepts too (a strong fingerprint or face, or the PIN).
     */
    fun strong(act: BrowserActivity, title: String, text: String, no: () -> Unit = {}, then: () -> Unit) {
        if (!locked(act)) return noLock(act, no)
        val ok = {
            until = SystemClock.elapsedRealtime() + OPEN_FOR
            then()
        }
        if (Build.VERSION.SDK_INT >= 30) {
            BiometricPrompt.Builder(act).setTitle(title).setDescription(text).setConfirmationRequired(true).setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL).build()
                .authenticate(CancellationSignal(), act.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) = ok()
                    override fun onAuthenticationError(code: Int, s: CharSequence?) = no()
                })
        } else {
            @Suppress("DEPRECATION")
            val i = act.getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent(title, text) ?: return noLock(act, no)
            act.forResult(i) { r, _ -> act.window.decorView.hideKeyboard(); if (r == android.app.Activity.RESULT_OK) ok() else no() }
        }
    }

    fun noLock(act: BrowserActivity, no: () -> Unit) {
        act.confirm(t("Önce telefonuna ekran kilidi koy"), t("Şifreler ve kartlar yalnız ekran kilidi (parmak izi, PIN ya da desen) olan telefonda saklanır ve gösterilir. Yoksa telefonu eline alan herkes hepsini görebilirdi."), "Ekran kilidi kur", onNo = no) {
            no()
            try { act.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } catch (e: Exception) { act.toast(t("Telefonun ayarlarından güvenlik bölümüne gir")) }
        }
    }
}

/** Copies a password: hidden in the clipboard preview and taken away again after 45 seconds. */
fun BrowserActivity.copySecret(text: String) {
    val cm = getSystemService(ClipboardManager::class.java)
    cm.setPrimaryClip(ClipData.newPlainText("Rota", text).apply {
        description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    })
    toast(t("Şifre kopyalandı; 45 saniye sonra panodan silinir"))
    mainHandler.removeCallbacks(ClipCleaner)
    mainHandler.postDelayed(ClipCleaner, 45000)
}

private object ClipCleaner : Runnable {
    override fun run() {
        val cm = App.it.getSystemService(ClipboardManager::class.java)
        // In the background Android doesn't say what is in the clipboard: then it is emptied to be safe.
        val label = cm.primaryClipDescription?.label
        if (label != null && label != "Rota") return
        if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip() else cm.setPrimaryClip(ClipData.newPlainText("", ""))
    }
}
