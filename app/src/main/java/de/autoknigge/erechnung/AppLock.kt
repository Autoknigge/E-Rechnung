package de.autoknigge.erechnung

import android.content.Context
import android.os.Build
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** App-Sperre: Fingerabdruck / Gerätesperre (Android) oder ein eigenes App-Passwort. */
object AppLock {
    private const val PREFS = "sicherung"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** none, device oder password */
    fun mode(ctx: Context): String = prefs(ctx).getString("lock", "none") ?: "none"
    fun setMode(ctx: Context, m: String) { prefs(ctx).edit().putString("lock", m).apply() }

    private fun authenticators(): Int =
        if (Build.VERSION.SDK_INT >= 30) BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        else BiometricManager.Authenticators.BIOMETRIC_WEAK

    fun deviceAuthAvailable(ctx: Context): Boolean =
        try { BiometricManager.from(ctx).canAuthenticate(authenticators()) == BiometricManager.BIOMETRIC_SUCCESS } catch (e: Exception) { false }

    fun authenticate(act: FragmentActivity, title: String, subtitle: String, ok: () -> Unit, fail: () -> Unit = {}) {
        val cb = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { ok() }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { fail() }
        }
        val b = BiometricPrompt.PromptInfo.Builder().setTitle(title).setSubtitle(subtitle)
        if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(authenticators()) else b.setNegativeButtonText("Abbrechen")
        try {
            BiometricPrompt(act, ContextCompat.getMainExecutor(act), cb).authenticate(b.build())
        } catch (e: Exception) { fail() }
    }

    private fun hash(pw: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pw.toCharArray(), salt, 100_000, 256)
        val h = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return h
    }

    fun setPassword(ctx: Context, pw: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs(ctx).edit().putString("lockpw", Base64.encodeToString(salt, Base64.NO_WRAP) + ":" + Base64.encodeToString(hash(pw, salt), Base64.NO_WRAP)).apply()
    }

    fun checkPassword(ctx: Context, pw: String): Boolean {
        val s = prefs(ctx).getString("lockpw", null) ?: return false
        val p = s.split(":")
        if (p.size != 2) return false
        return try { MessageDigest.isEqual(hash(pw, Base64.decode(p[0], Base64.NO_WRAP)), Base64.decode(p[1], Base64.NO_WRAP)) } catch (e: Exception) { false }
    }
}
