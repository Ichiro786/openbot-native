package bot.openbot.nativeapp.ui.settings

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import bot.openbot.nativeapp.ui.common.SettingRow
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Vault
import bot.openbot.nativeapp.data.Workspace
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.*
import kotlin.coroutines.resume

@androidx.annotation.RequiresApi(30)
internal suspend fun authenticate(context: android.content.Context, action: String) =
    suspendCancellableCoroutine { result ->
        val signal = CancellationSignal()
        result.invokeOnCancellation { signal.cancel() }
        fun finish(success: Boolean) {
            if (result.isActive) result.resume(success)
        }
        BiometricPrompt.Builder(context)
            .setTitle(action)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setConfirmationRequired(true)
            .setNegativeButton("Cancel", context.mainExecutor) { _, _ -> finish(false) }
            .build().authenticate(signal, context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(value: BiometricPrompt.AuthenticationResult) = finish(true)
                override fun onAuthenticationError(code: Int, text: CharSequence) = finish(false)
            })
    }
