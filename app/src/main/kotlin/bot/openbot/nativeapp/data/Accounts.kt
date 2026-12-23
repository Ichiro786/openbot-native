package bot.openbot.nativeapp.data

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import bot.openbot.nativeapp.protocol.AccountClient
import bot.openbot.nativeapp.protocol.AccountCloud
import bot.openbot.nativeapp.protocol.AccountError
import bot.openbot.nativeapp.protocol.AccountGrant
import bot.openbot.nativeapp.protocol.AccountProfile
import bot.openbot.nativeapp.protocol.EmailAttempt
import bot.openbot.nativeapp.protocol.Place
import bot.openbot.nativeapp.protocol.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What the account screens show. `step` is where a sign-in stands. */
data class AccountState(
    val profile: AccountProfile? = null,
    val photo: ImageBitmap? = null,
    val clouds: List<AccountCloud> = emptyList(),
    val providers: List<String> = emptyList(),
    val step: SignInStep = SignInStep.Idle,
    val server: String? = null,
)

internal fun bot.openbot.nativeapp.protocol.openbot.AccountUser.accountProfile(api: String): AccountProfile {
    val address = avatarUrl?.let { url ->
        if (url.startsWith("/") && !url.startsWith("//") && '\\' !in url) api.toHttpUrlOrNull()?.resolve(url)?.toString()
        else url
    }
    return AccountProfile(id, email, name?.trim()?.ifBlank { null }, AccountClient.photo(address))
}

internal fun AccountProfile.initials(): String =
    (name ?: email.substringBefore('@')).trim().split(Regex("""\s+""")).filter(String::isNotBlank)
        .take(2).map { it.first().uppercaseChar() }.joinToString("").ifBlank { "?" }

internal suspend fun AccountClient.loadAccountPhoto(url: String): ImageBitmap? {
    val bytes = photoBytes(url) ?: return null
    return withContext(Dispatchers.Default) {
        // Decode a bounded portrait even if the server sends a very large, highly compressed source.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 256) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?.asImageBitmap()
    }
}

sealed interface SignInStep {
    data object Idle : SignInStep
    data object Working : SignInStep
    /** In the browser: the deep link back finishes it. */
    data class Browser(val provider: String) : SignInStep
    data class Code(val attempt: EmailAttempt, val triesLeft: Int = 5) : SignInStep
    data class Failed(val message: String) : SignInStep
}

/**
 * The OpenBot account on this phone: its session sealed in the [Vault], checked on launch (which also keeps it alive), signed
 * in by email code, a desktop's phone code or a provider in the browser, and able to wake the account's own Cloud.
 */
class Accounts(private val scope: CoroutineScope, private val vault: Vault, private val client: AccountClient) {
    private val _state = MutableStateFlow(AccountState())
    val state: StateFlow<AccountState> = _state
    @Volatile private var grant: AccountGrant? = null

    /** The session kept from last time, then checked with the service; only the service saying it is gone signs out. */
    fun restore(kept: AccountGrant?) {
        scope.launch { _state.update { it.copy(providers = client.providers()) } }
        val saved = kept?.takeIf { it.origin == client.origin && it.expiresAt > System.currentTimeMillis() } ?: return
        grant = saved
        _state.update { it.copy(profile = saved.account) }
        scope.launch { refresh() }
    }

    suspend fun refresh() {
        val current = grant ?: return
        try {
            val session = client.session(current)
            val next = current.copy(expiresAt = session.expiresAt, account = session.account)
            grant = next
            if (next != current) runCatching { vault.update { it.copy(account = next) } }
            _state.update { it.copy(profile = session.account, clouds = session.clouds) }
            loadPhoto(session.account)
        } catch (e: AccountError) {
            if (e.status == 401) forgetLocally()
        } catch (_: Exception) {
            loadPhoto(current.account)
        }
    }

    private suspend fun loadPhoto(profile: AccountProfile) {
        val url = profile.avatarUrl ?: return _state.update { it.copy(photo = null) }
        val bytes = client.photoBytes(url) ?: return
        val image = withContext(Dispatchers.Default) { runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull() }
        if (image != null) _state.update { it.copy(photo = image) }
    }

    private suspend fun adopt(next: AccountGrant) {
        val before = grant
        vault.update {
            check(it.sessions.isEmpty())
            it.copy(account = next, pendingSignIn = null)
        }
        grant = next
        _state.update { it.copy(profile = next.account, step = SignInStep.Idle) }
        if (before != null && before.token != next.token) client.signOut(before)
        refresh()
    }

    private fun failed(e: Throwable): String = when ((e as? AccountError)?.code) {
        "invalid_code", "wrong_code" -> "That code isn't right."
        "expired" -> "That code expired. Ask for a new one."
        "used" -> "That code was already used."
        "rate_limited" -> "Too many tries. Wait a minute and try again."
        "signup_closed" -> "New accounts can't be made right now."
        "identity_taken" -> "That sign-in belongs to another OpenBot account."
        "oauth_denied" -> "Sign-in was cancelled."
        "invalid_state" -> "That sign-in was started somewhere else. Try again from here."
        "invalid_email" -> "That email address doesn't look right."
        "provider_unavailable" -> "That sign-in isn't available right now."
        else -> if (e is AccountError && e.status > 0) "OpenBot couldn't sign you in. Try again." else "Can't reach theme. Check your connection."
    }

    private fun run(block: suspend () -> Unit) {
        _state.update { it.copy(step = SignInStep.Working) }
        scope.launch {
            try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                _state.update { it.copy(step = SignInStep.Failed(failed(e))) }
            }
        }
    }

    fun emailStart(email: String) = run {
        val attempt = client.emailStart(email)
        _state.update { it.copy(step = SignInStep.Code(attempt)) }
    }

    fun emailVerify(code: String) {
        val step = _state.value.step as? SignInStep.Code ?: return
        _state.update { it.copy(step = SignInStep.Working) }
        scope.launch {
            try {
                adopt(client.emailVerify(step.attempt, code))
            } catch (e: AccountError) {
                val wrong = e.code == "invalid_code" || e.code == "wrong_code"
                _state.update { it.copy(step = if (wrong && step.triesLeft > 1) step.copy(triesLeft = step.triesLeft - 1) else SignInStep.Failed(failed(e))) }
            } catch (e: Exception) {
                _state.update { it.copy(step = SignInStep.Failed(failed(e))) }
            }
        }
    }

    fun phoneCode(code: String) = run { adopt(client.phoneCode(code)) }

    /** The browser address for a provider sign-in; its verifier is sealed first, so the link back can only finish this one. */
    suspend fun providerStart(provider: String): String {
        val (url, pending) = client.providerStart(provider)
        vault.update {
            check(it.sessions.isEmpty())
            it.copy(pendingSignIn = pending)
        }
        _state.update { it.copy(step = SignInStep.Browser(provider)) }
        return url
    }

    fun providerFinish(link: String) = run {
        val pending = vault.read().pendingSignIn
        runCatching { vault.update { it.copy(pendingSignIn = null) } }
        adopt(client.providerFinish(link, pending))
    }

    fun dismiss() { _state.update { it.copy(step = SignInStep.Idle) } }

    fun signOut() {
        val current = grant ?: return
        scope.launch {
            forgetLocally()
            client.signOut(current)
        }
    }

    private suspend fun forgetLocally() {
        grant = null
        runCatching { vault.update { it.copy(account = null, pendingSignIn = null) } }
        _state.update { AccountState(providers = it.providers) }
    }

    /** The account's own Cloud this place is, matched by its public address. */
    private fun cloudOf(place: Place): AccountCloud? {
        val addresses = (listOfNotNull(place.origin) + place.via.filterIsInstance<Route.Https>().map { it.url }).toSet()
        return _state.value.clouds.firstOrNull { it.origin != null && it.origin in addresses }
    }

    fun cloudAccount(place: () -> Place): CloudAccount = object : CloudAccount {
        override fun owns() = grant != null && cloudOf(place()) != null
        override fun sleeping() = cloudOf(place())?.asleep == true
        override suspend fun wake(paused: Boolean): Boolean {
            val current = grant ?: return false
            if (cloudOf(place()) == null) return false
            return runCatching { client.wake(current, paused) != "asleep" }.getOrDefault(false)
        }
    }
}
