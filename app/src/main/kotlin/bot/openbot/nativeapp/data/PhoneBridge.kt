package bot.openbot.nativeapp.data

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import bot.openbot.nativeapp.BuildConfig
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.PhoneApps
import bot.openbot.nativeapp.protocol.PhoneJob
import bot.openbot.nativeapp.protocol.PhoneSelf
import bot.openbot.nativeapp.protocol.WorkspaceClient
import bot.openbot.nativeapp.protocol.failPhoneJob
import bot.openbot.nativeapp.protocol.finishPhoneJob
import bot.openbot.nativeapp.protocol.leasePhoneJob
import bot.openbot.nativeapp.protocol.nextPhoneJob
import bot.openbot.nativeapp.protocol.registerPhone
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.protocol.unregisterPhone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.TimeZone
import java.util.UUID

/** What the Phone apps screen shows. */
data class PhoneAppsState(
    val enabled: Boolean = false,
    /** The apps the person chose to offer (before OS permission). */
    val offered: Set<String> = emptySet(),
    val registered: PhoneSelf? = null,
    val listening: Boolean = false,
    val lastJob: String? = null,
    val error: String? = null,
)

/** A message a bot prepared: shown to the person, who decides whether to open it in their messaging app. */
data class PreparedMessage(val app: String, val to: String, val number: String?, val text: String, internal val answer: CompletableDeferred<Boolean>)

/**
 * Offers this phone's apps to the workspace while dusk bot is on screen: registers what the person allowed (and the OS
 * granted), long-polls `/api/phones/self/jobs`, and runs each job with [PhoneTools]. Nothing runs in the background:
 * when the app leaves the screen the poll stops and the workspace reports the phone as offline to its bots.
 */
class PhoneBridge(private val context: Context, private val scope: CoroutineScope, private val client: () -> WorkspaceClient?) {
    private val prefs = context.getSharedPreferences("phone_apps", Context.MODE_PRIVATE)
    val tools = PhoneTools(context)

    private val _state = MutableStateFlow(PhoneAppsState(prefs.getBoolean("enabled", false), prefs.getStringSet("offered", null) ?: PhoneApps.ANDROID_CAPABILITIES.toSet()))
    val state: StateFlow<PhoneAppsState> = _state

    private val _prepared = MutableStateFlow<PreparedMessage?>(null)
    val prepared: StateFlow<PreparedMessage?> = _prepared

    private var loop: Job? = null
    @Volatile private var inFront = false

    private val installId: String = prefs.getString("installId", null)?.takeIf(PhoneApps::validInstallId)
        ?: ("android-" + UUID.randomUUID().toString().replace("-", "").take(24)).also { prefs.edit { putString("installId", it) } }

    init {
        scope.launch(Dispatchers.Main) {
            val lifecycle = ProcessLifecycleOwner.get().lifecycle
            inFront = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) { inFront = true; refresh() }
                override fun onStop(owner: LifecycleOwner) { inFront = false; stopLoop() }
            })
            refresh()
        }
    }

    /** The OS grant each offered app holds now; an app with no grant isn't offered to the workspace. */
    fun capabilities(): Map<String, String> {
        val offered = _state.value.offered
        val g = tools::granted
        return buildMap {
            if ("calendar" in offered && g(Manifest.permission.READ_CALENDAR)) put("calendar", if (g(Manifest.permission.WRITE_CALENDAR)) "full" else "limited")
            if ("contacts" in offered && g(Manifest.permission.READ_CONTACTS)) put("contacts", if (g(Manifest.permission.WRITE_CONTACTS)) "full" else "limited")
            if ("location" in offered && (g(Manifest.permission.ACCESS_FINE_LOCATION) || g(Manifest.permission.ACCESS_COARSE_LOCATION))) put("location", "when_in_use")
            if ("messages" in offered) put("messages", "send")
        }
    }

    fun setEnabled(on: Boolean) {
        prefs.edit { putBoolean("enabled", on) }
        _state.update { it.copy(enabled = on, error = null) }
        if (on) refresh() else disconnect()
    }

    fun setOffered(capability: String, on: Boolean) {
        val next = _state.value.offered.let { if (on) it + capability else it - capability }
        prefs.edit { putStringSet("offered", next) }
        _state.update { it.copy(offered = next) }
        refresh()
    }

    /** Registers again (after a permission change, a toggle, a new workspace) and makes sure the poll runs while on screen. */
    fun refresh() {
        if (!_state.value.enabled) return
        val c = client() ?: return
        scope.launch {
            try {
                val self = c.registerPhone(PhoneApps.registration(installId, deviceName(), BuildConfig.VERSION_NAME, TimeZone.getDefault().id, capabilities()))
                _state.update { it.copy(registered = self, error = null) }
                if (inFront) startLoop(c)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                _state.update { it.copy(error = why(e, "Couldn't register this phone")) }
            }
        }
    }

    /** The workspace (or its connection) changed: drop the poll on the old client and register with the new one. */
    fun reconnect() { stopLoop(); _state.update { it.copy(registered = null) }; refresh() }

    /** Removes this phone from the workspace: its bots can no longer reach it. */
    fun disconnect() {
        stopLoop()
        val c = client()
        _state.update { it.copy(registered = null) }
        if (c != null) scope.launch { runCatching { c.unregisterPhone() } }
    }

    private fun startLoop(c: WorkspaceClient) {
        if (loop?.isActive == true) return
        loop = scope.launch {
            _state.update { it.copy(listening = true) }
            var failures = 0
            try {
                while (isActive && inFront && _state.value.enabled) {
                    val job = try { c.nextPhoneJob().also { failures = 0 } } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        if ((e as? HttpError)?.status == 404) { refresh(); return@launch }
                        _state.update { it.copy(error = why(e, "Lost the workspace")) }
                        delay(minOf(30_000L, 2_000L shl minOf(failures++, 4)))
                        continue
                    }
                    if (job != null) handle(c, job)
                }
            } finally {
                _state.update { it.copy(listening = false) }
            }
        }
    }

    private fun stopLoop() { loop?.cancel(); loop = null }

    private suspend fun handle(c: WorkspaceClient, job: PhoneJob) {
        if (!runCatching { c.leasePhoneJob(job.id) }.getOrDefault(false)) return
        _state.update { it.copy(lastJob = describe(job.tool), error = null) }
        try {
            val result = if (job.tool.startsWith("PHONE_SEND_")) prepare(job) else tools.run(job)
            if (result.toString().toByteArray().size > PhoneApps.MAX_RESULT_BYTES) c.failPhoneJob(job.id, PhoneApps.Failure.TooLarge, "The answer is too large; ask for a shorter range.")
            else c.finishPhoneJob(job.id, result)
        } catch (e: CancellationException) {
            withContext(kotlinx.coroutines.NonCancellable) { runCatching { c.failPhoneJob(job.id, PhoneApps.Failure.ForegroundRequired, "dusk bot left the screen on the phone.") } }
            throw e
        } catch (e: PhoneRefusal) {
            runCatching { c.failPhoneJob(job.id, e.failure, e.message ?: "Refused") }
        } catch (e: SecurityException) {
            runCatching { c.failPhoneJob(job.id, PhoneApps.Failure.Denied, "This phone hasn't allowed that.") }
        } catch (e: Exception) {
            Log.w("PhoneBridge", "job ${job.tool} failed", e)
            runCatching { c.failPhoneJob(job.id, PhoneApps.Failure.Unsupported, e.message ?: "The phone couldn't do that.") }
        }
    }

    /** Asks the person; on yes opens Messages or WhatsApp with the text filled in, and they send it there. Never sends by itself. */
    private suspend fun prepare(job: PhoneJob): JsonObject {
        val app = if (job.tool == "PHONE_SEND_WHATSAPP") "whatsapp" else "messages"
        val to = job.arguments.str("to")?.trim().orEmpty()
        val text = job.arguments.str("text").orEmpty()
        if (to.isEmpty() || text.isEmpty()) throw PhoneRefusal(PhoneApps.Failure.Unsupported, "A message needs 'to' and 'text'.")
        val number = if (PhoneApps.looksLikeNumber(to)) to else tools.numbersFor(to).firstOrNull()?.second
        if (number == null && app == "whatsapp") throw PhoneRefusal(PhoneApps.Failure.NotFound, "No phone number for \"$to\" on this phone. Give a number with its country code.")
        val answer = CompletableDeferred<Boolean>()
        _prepared.value = PreparedMessage(app, to, number, text, answer)
        val yes = try { withTimeoutOrNull(110_000) { answer.await() } } finally { _prepared.value = null }
        when (yes) {
            null -> throw PhoneRefusal(PhoneApps.Failure.Timeout, "The person didn't answer.")
            false -> throw PhoneRefusal(PhoneApps.Failure.Denied, "The person chose not to send it.")
            true -> Unit
        }
        val opened = withContext(Dispatchers.Main) { open(app, number, text) }
        if (!opened) throw PhoneRefusal(PhoneApps.Failure.Unsupported, if (app == "whatsapp") "WhatsApp isn't installed on this phone." else "No messaging app on this phone.")
        return buildJsonObject {
            put("prepared", true); put("app", app); put("to", to); number?.let { put("number", it) }
            put("note", "Opened with the text filled in; it goes only when the person taps Send there.")
        }
    }

    private fun open(app: String, number: String?, text: String): Boolean {
        val intent = if (app == "whatsapp") {
            val digits = number?.let(PhoneApps::whatsAppNumber) ?: return false
            Intent(Intent.ACTION_VIEW, "https://wa.me/$digits?text=${Uri.encode(text)}".toUri()).setPackage("com.whatsapp")
        } else {
            Intent(Intent.ACTION_SENDTO, "smsto:${Uri.encode(number.orEmpty())}".toUri()).putExtra("sms_body", text)
        }
        return try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: ActivityNotFoundException) {
            if (app == "whatsapp") runCatching { context.startActivity(intent.setPackage(null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess else false
        }
    }

    fun answer(message: PreparedMessage, send: Boolean) { message.answer.complete(send) }

    private fun deviceName() =
        android.provider.Settings.Global.getString(context.contentResolver, android.provider.Settings.Global.DEVICE_NAME) ?: "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"

    private fun why(e: Exception, fallback: String) = ((e as? HttpError)?.answer as? JsonObject)?.str("error") ?: e.message?.takeIf { e !is HttpError } ?: fallback

    companion object {
        fun describe(tool: String) = when {
            tool.contains("EVENT") || tool.contains("FREE_TIME") || tool.contains("INVITE") -> "Calendar"
            tool.contains("CONTACT") -> "Contacts"
            tool.contains("LOCATION") || tool.contains("PLACES") -> "Location"
            tool.startsWith("PHONE_SEND_") -> "Messages"
            else -> tool.removePrefix("PHONE_").lowercase().replace('_', ' ')
        }
    }
}
