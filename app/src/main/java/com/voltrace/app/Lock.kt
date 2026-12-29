package com.voltrace.app

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * App lock. Uses the phone's own fingerprint, face or screen-lock PIN/pattern/password, so
 * Voltrace never stores a secret of its own.
 */
object Lock {
    private const val BOTH = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    private fun deviceSecure(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    /** Null when the lock can be used; otherwise what the user has to do first. */
    fun problem(context: Context): String? {
        if (BiometricManager.from(context).canAuthenticate(BOTH) == BiometricManager.BIOMETRIC_SUCCESS) return null
        // Some phones report their fingerprint reader as unavailable to apps; the screen lock still works.
        if (deviceSecure(context)) return null
        return "This phone has no screen lock. Add a PIN, pattern, password or fingerprint in the phone's settings, then try again."
    }

    fun prompt(activity: FragmentActivity, onSuccess: () -> Unit) {
        val biometricsUsable = BiometricManager.from(activity).canAuthenticate(BOTH) == BiometricManager.BIOMETRIC_SUCCESS
        // Screen lock alone can only be requested on Android 11+; older versions need the combined form.
        val allowed = if (!biometricsUsable && Build.VERSION.SDK_INT >= 30) DEVICE_CREDENTIAL else BOTH
        val prompt = BiometricPrompt(
            activity, ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    // Backing out is not an error worth a message; anything else is.
                    val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    if (!cancelled) Toast.makeText(activity, "Could not unlock: $errString", Toast.LENGTH_LONG).show()
                }
            },
        )
        try {
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Unlock Voltrace")
                    .setSubtitle("Confirm it's you to change rules")
                    .setAllowedAuthenticators(allowed)
                    .build()
            )
        } catch (e: Exception) {
            Toast.makeText(activity, "Could not show the unlock prompt: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
