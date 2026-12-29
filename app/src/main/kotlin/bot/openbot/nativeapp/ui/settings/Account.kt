package bot.openbot.nativeapp.ui.settings

import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import bot.openbot.nativeapp.data.emailError
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.common.SettingsSkeleton
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.data.AccountState
import bot.openbot.nativeapp.data.initials
import bot.openbot.nativeapp.data.SignInStep
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.GlassDialog
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow

@Composable
fun AccountScreen(model: AppModel, onBack: () -> Unit, navigate: (String) -> Unit = {}) {
    val account by model.account.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.refreshAccount() }
    val reduced = LocalOpenBot.current.reducedMotion
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().testTag("account")) {
        GlassTopBar("Account", onBack)
        AnimatedContent(
            account.profile != null,
            modifier = Modifier.weight(1f).clipToBounds().verticalScroll(rememberScrollState()),
            transitionSpec = {
                if (reduced) fadeIn() togetherWith fadeOut()
                else (fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) +
                    slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { it / 12 }) togetherWith fadeOut()
            },
            label = "account",
        ) { signedIn ->
            if (signedIn) SignedIn(model, account, navigate)
            else if (model.openBotActive) SettingsSkeleton(3)
            else SignIn(model, account)
        }
    }
}

@Composable
private fun SignedIn(model: AppModel, account: AccountState, navigate: (String) -> Unit) {
    val profile = account.profile ?: return
    var leaving by remember { mutableStateOf(false) }
    Column {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(96.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                val photo = account.photo
                if (photo != null) Image(photo, null, Modifier.size(96.dp), contentScale = ContentScale.Crop)
                else Text(profile.initials(), style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(14.dp))
            Text(profile.name ?: profile.email.substringBefore('@'), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.testTag("account.name"))
            Text(profile.email, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            account.server?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (account.clouds.isNotEmpty()) {
            SectionLabel("Your OpenBot clouds")
            account.clouds.forEach { cloud ->
                SettingRow(
                    cloud.name,
                    listOfNotNull(
                        when {
                            cloud.asleep -> "Asleep · wakes when you open OpenBot or message a bot"
                            cloud.status == "ready" -> "Awake"
                            else -> cloud.status.replaceFirstChar { it.uppercase() }
                        },
                        cloud.origin?.removePrefix("https://"),
                    ).joinToString(" · "),
                    Icons.Rounded.Cloud,
                )
            }
        }
        if (model.openBotActive) {
            val workspace by model.workspace.collectAsStateWithLifecycle()
            workspace?.takeIf { it.isOpenBot }?.let { OpenBotAccount(model, it, profile.name.orEmpty(), navigate) }
            SectionLabel("This phone")
            SettingRow("Sign out", "Remove this OpenBot server session from this phone", Icons.AutoMirrored.Rounded.Logout, onClick = { leaving = true })
        } else {
            val uri = LocalUriHandler.current
            if (account.clouds.any { it.status.contains("trial", ignoreCase = true) || it.status.contains("paused", ignoreCase = true) }) {
                SectionLabel("Billing & plan")
                SettingRow("Manage billing or trial", "View subscription status and invoices on OpenBot", Icons.AutoMirrored.Rounded.OpenInNew, onClick = { runCatching { uri.openUri("https://openbot.run") } })
            }
            SectionLabel("This phone")
            SettingRow("Manage avatar & account", "Update profile photo, billing, or delete account on OpenBot", Icons.AutoMirrored.Rounded.OpenInNew, onClick = { runCatching { uri.openUri("https://openbot.run") } })
            SettingRow("Sign out", "Your paired workspaces stay on this phone", Icons.AutoMirrored.Rounded.Logout, onClick = { leaving = true })
        }
    }
    if (leaving) {
        GlassDialog(
            "Sign out of ${profile.email}?",
            if (model.openBotActive) "This removes the current server session and its device identity. Other servers stay paired."
            else "Paired workspaces and their chats stay on this phone.",
            onDismiss = { leaving = false },
            confirm = DialogAction("Sign out", "account.signOut.confirm", destructive = true) { model.signOut(); leaving = false },
            dismiss = DialogAction("Cancel") { leaving = false },
            tag = "account.signOut",
        )
    }
}

@Composable
private fun SignIn(model: AppModel, account: AccountState) {
    val uri = LocalUriHandler.current
    var email by rememberSaveable { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var phoneCode by remember { mutableStateOf("") }
    var usePhoneCode by rememberSaveable { mutableStateOf(false) }
    var entering by rememberSaveable { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val step = account.step
    val busy = step is SignInStep.Working
    val verifying = step is SignInStep.Code
    if (entering || verifying) {
        val close = { entering = false; code = ""; problem = null; model.dismissSignIn() }
        GlassDialog(if (verifying) "Verify email" else "Sign in by email", onDismiss = close,
            dismissible = !busy, scrollBody = true,
            confirm = DialogAction(when {
                busy -> "Working…"
                verifying -> "Sign in"
                else -> "Send code"
            }, if (verifying) "account.verify" else "account.sendCode", enabled = !busy) {
                if (verifying) {
                    if (code.length == 8) model.signInCode(code) else problem = "Enter all eight digits."
                } else {
                    problem = emailError(email)
                    if (problem == null) model.signInEmail(email)
                }
            },
            dismiss = DialogAction("Cancel", enabled = !busy, onClick = close),
        ) {
            when (step) {
                SignInStep.Working -> LoadingIndicator()
                is SignInStep.Code -> {
                    Text("Enter the 8-digit code sent to ${step.attempt.email}.")
                    OutlinedTextField(code, { code = it.filter(Char::isDigit).take(8); problem = null },
                        Modifier.fillMaxWidth().testTag("account.code").semantics { contentType = ContentType.SmsOtpCode },
                        label = { Text("Code") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done))
                    if (step.triesLeft < 5) Text("Incorrect code. ${step.triesLeft} tries left.", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { code = ""; problem = null; model.dismissSignIn() }) { Text("Use another email") }
                }
                else -> {
                    OutlinedTextField(email, { email = it.trim().take(254); problem = null },
                        Modifier.fillMaxWidth().testTag("account.email").semantics { contentType = ContentType.EmailAddress },
                        label = { Text("Email") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done))
                    if (step is SignInStep.Failed) Text(step.message, color = MaterialTheme.colorScheme.error)
                }
            }
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
    Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.height(8.dp))
        Text("Sign in to OpenBot", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Your account puts your photo here and lets this phone wake your OpenBot cloud from the account, whichever network it is on.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!entering && step is SignInStep.Failed) {
            Text(step.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("account.error"))
        }
        when {
            step is SignInStep.Working -> Box(Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
            step is SignInStep.Browser -> {
                Text("Finish signing in in the browser. OpenBot opens again by itself.", style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = model::dismissSignIn) { Text("Cancel") }
            }
            step is SignInStep.Code -> Unit
            usePhoneCode -> {
                Text("On your computer, open OpenBot's Settings and choose to sign in a phone. Type the code it shows.", style = MaterialTheme.typography.bodyLarge)
                OutlinedTextField(
                    phoneCode, { phoneCode = it.filter(Char::isLetter).uppercase().take(8) }, Modifier.fillMaxWidth().testTag("account.phoneCode"),
                    label = { Text("Code from your computer") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, shape = RoundedCornerShape(18.dp),
                )
                Button(onClick = { model.signInPhoneCode(phoneCode) }, enabled = phoneCode.length == 8, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Sign in") }
                TextButton(onClick = { phoneCode = ""; usePhoneCode = false; model.dismissSignIn() }) { Text("Sign in another way") }
            }
            else -> {
                if ("google" in account.providers) {
                    FilledTonalButton(
                        onClick = { model.signInWith("google") { uri.openUri(it) } },
                        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("account.google"),
                    ) { Text("Continue with Google") }
                }
                Button(onClick = { entering = true; model.dismissSignIn() }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Text("Sign in by email")
                }
                SettingRow("Use a code from your computer", "When OpenBot on your computer is signed in", Icons.Rounded.Computer, onClick = { usePhoneCode = true; model.dismissSignIn() })
            }
        }
        Text(
            "Signing in never changes how this phone reaches your workspaces: pairing stays as it is.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Start,
        )
        Spacer(Modifier.height(24.dp))
    }
}
