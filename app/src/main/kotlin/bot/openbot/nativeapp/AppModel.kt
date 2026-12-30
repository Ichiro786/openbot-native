package bot.openbot.nativeapp

import bot.openbot.nativeapp.platform.*
import bot.openbot.nativeapp.data.replaceIdentity
import bot.openbot.nativeapp.ui.chat.ComposerState
import bot.openbot.nativeapp.data.draftKey
import bot.openbot.nativeapp.data.Push
import bot.openbot.nativeapp.data.pinIdentity
import bot.openbot.nativeapp.protocol.exchangeSlack
import android.app.Application
import io.github.ichiro786.openbotnative.data.openbot.HostKey
import io.github.ichiro786.openbotnative.data.openbot.pairOpenBot
import io.github.ichiro786.openbotnative.data.openbot.restoreSession
import io.github.ichiro786.openbotnative.data.openbot.revoke
import bot.openbot.nativeapp.protocol.openbot.AccountSession
import bot.openbot.nativeapp.protocol.openbot.EmailAuth
import bot.openbot.nativeapp.protocol.openbot.EmailChallenge
import bot.openbot.nativeapp.protocol.openbot.EmailSession
import bot.openbot.nativeapp.protocol.openbot.MobileCredential
import bot.openbot.nativeapp.protocol.openbot.RemoteHost
import bot.openbot.nativeapp.protocol.openbot.decodeStoredSession
import bot.openbot.nativeapp.protocol.openbot.follow
import kotlinx.coroutines.NonCancellable
import bot.openbot.nativeapp.protocol.openbot.AccountClient as MobileAccount
import bot.openbot.nativeapp.protocol.openbot.RemoteDirectory
import bot.openbot.nativeapp.protocol.openbot.TransportError
import bot.openbot.nativeapp.protocol.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.net.ConnectivityManager
import android.net.Network
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import android.os.Build
import android.provider.Settings.Global
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import bot.openbot.nativeapp.data.AccountState
import bot.openbot.nativeapp.data.accountProfile
import bot.openbot.nativeapp.data.loadAccountPhoto
import bot.openbot.nativeapp.data.Accounts
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.data.SavedPlace
import bot.openbot.nativeapp.data.SealedPlaceStore
import bot.openbot.nativeapp.protocol.InstaBoxClient
import bot.openbot.nativeapp.protocol.InstaBoxLink
import bot.openbot.nativeapp.data.Settings
import bot.openbot.nativeapp.data.Vault
import bot.openbot.nativeapp.data.VaultContents
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.AccountClient
import bot.openbot.nativeapp.protocol.HomeLayout
import bot.openbot.nativeapp.protocol.FolderOrder
import bot.openbot.nativeapp.protocol.putSyncedPref
import bot.openbot.nativeapp.protocol.syncedPrefs
import bot.openbot.nativeapp.protocol.AccountDevice
import bot.openbot.nativeapp.protocol.Codec
import bot.openbot.nativeapp.protocol.DeviceInfo
import bot.openbot.nativeapp.protocol.DeepLinkTarget
import bot.openbot.nativeapp.protocol.DeepLinks
import bot.openbot.nativeapp.protocol.Links
import bot.openbot.nativeapp.protocol.PairException
import bot.openbot.nativeapp.protocol.PairFailure
import bot.openbot.nativeapp.protocol.Pairing
import bot.openbot.nativeapp.protocol.Route
import bot.openbot.nativeapp.protocol.Scanned
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SharedDraft(val text: String, val files: List<android.net.Uri>, val destination: String? = null)

data class OpenTarget(val botId: String? = null, val roomId: String? = null, val threadId: String? = null, val pluginId: String? = null, val openAccount: Boolean = false, val installUrl: String? = null, val environmentId: String? = null, val panelTarget: String? = null,
    /** The hashed name of a thread inside the opened chat, from an alert about it. */
    val task: String? = null) {
    fun resolve(snapshot: bot.openbot.nativeapp.data.WorkspaceState): OpenTarget? {
        if (!snapshot.loaded) return null
        if (threadId == null || botId != null || roomId != null) return this
        val bot = snapshot.bots.firstOrNull { b -> b.threadId == threadId || b.tasks.any { it.threadId == threadId } }
        if (bot != null) return copy(botId = bot.id)
        return snapshot.rooms.firstOrNull { it.threadId == threadId }?.let { copy(roomId = it.id) }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AppModel(application: Application) : AndroidViewModel(application) {
    private val vault = Vault(application)
    val settings = Settings(application)
    private val drafts = mutableMapOf<String, ComposerState>()

    internal fun composer(place: String, bot: String?, room: String?, thread: String): ComposerState {
        val key = draftKey(place, bot, room, thread)
        return drafts.getOrPut(key) { ComposerState() }
    }


    val appearance: StateFlow<Appearance?> = settings.appearance.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _vault = MutableStateFlow<VaultContents?>(null)
    val places: StateFlow<VaultContents?> = _vault
    private var loadingVault = false
    val vaultUnavailable = MutableStateFlow(false)

    private val accountClient = AccountClient(AccountClient.PRODUCTION, AccountDevice(deviceName(), BuildConfig.VERSION_NAME))
    private val accounts = Accounts(viewModelScope, vault, accountClient)
    private var accountPhoto: Job? = null
    private val mobileAccount = MutableStateFlow<AccountState?>(null)
    val account: StateFlow<AccountState> = mobileAccount.flatMapLatest {
        if (it == null) accounts.state else flowOf(it)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AccountState())
    val openBotActive get() = _vault.value?.sessions?.isNotEmpty() == true

    val instabox = InstaBoxClient()

    private val _workspace = MutableStateFlow<Workspace?>(null)
    val workspace: StateFlow<Workspace?> = _workspace

    /** This phone's calendar, contacts, location and messages, offered to the current workspace's bots while on screen. */
    val phone = bot.openbot.nativeapp.data.PhoneBridge(application, viewModelScope) { _workspace.value?.client }

    init {
        viewModelScope.launch {
            _workspace.flatMapLatest { ws -> ws?.state?.map { ws to (it.link is bot.openbot.nativeapp.data.Link.Online) } ?: flowOf(null to false) }
                .distinctUntilChanged()
                .collect { (ws, online) -> if (ws != null && online) phone.reconnect() }
        }
    }

    var pairLandingEntered = false
    private val session = PairSession()
    val pair = session.state
    private var pairing: Job? = null
    private val attemptKeys = mutableMapOf<String, bot.openbot.nativeapp.protocol.RelaySecrets>()

    private val _open = MutableSharedFlow<OpenTarget>(replay = 1, extraBufferCapacity = 4)
    val open = _open.asSharedFlow()

    private val _shared = MutableStateFlow<SharedDraft?>(null)
    val shared: StateFlow<SharedDraft?> = _shared

    private var shareJob: kotlinx.coroutines.Job? = null
    fun share(draft: SharedDraft, shortcut: String? = null) {
        shareJob?.cancel()
        _shared.value = null
        val safe = draft.copy(text = draft.text.take(20_000))
        if (shortcut == null) { _shared.value = safe; return }
        shareJob = viewModelScope.launch {
            val place = places.first { it != null }?.places?.map { it.place.id }
                ?.singleOrNull { shortcut.startsWith("share:$it:") }
            if (place == null) {
                _problems.tryEmit("That share target is unavailable.")
                return@launch
            }
            switchTo(place)
            val ws = workspace.value ?: return@launch
            val selected = settings.shareBots(place).first()
            val snapshot = ws.state.first { it.loaded }
            val bot = snapshot.bots.firstOrNull {
                !it.hidden && (selected == null || it.id in selected) && shareId(place, it.id) == shortcut
            }
            if (bot == null || workspace.value !== ws) {
                _problems.tryEmit("That share target is unavailable. Choose a bot in Settings.")
                return@launch
            }
            if (safe.files.isNotEmpty() || safe.text.isNotEmpty()) _shared.value = safe.copy(destination = shortcut)
            _open.emit(OpenTarget(botId = bot.id, threadId = bot.threadId))
        }
    }
    fun takeShared(draft: SharedDraft? = _shared.value) = _shared.compareAndSet(draft, null)
    fun opened() { _open.resetReplayCache() }

    /** The thread an alert was about, until its chat has opened it. */
    val openTask = MutableStateFlow<Pair<String, String>?>(null)

    private val connectivity = application.getSystemService(ConnectivityManager::class.java)
    private val joined = mutableMapOf<String, Workspace>()
    private val network = object : ConnectivityManager.NetworkCallback() {
        private val tracker = NetworkChanges<Network>()

        override fun onAvailable(network: Network) {
            val changed = tracker.available(network)
            viewModelScope.launch { nudgeAll(changed) }
        }

        override fun onLost(network: Network) {
            tracker.lost(network)
        }
    }
    @Volatile private var inFront = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    private var leftAt = 0L
    private val foreground = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            inFront = true
            StayConnected.start(getApplication())
            if (BuildConfig.BUILD_TYPE == "release") bot.openbot.nativeapp.data.Updater.checkDaily(getApplication())
            DevicePush.away.value = false
            val away = if (leftAt == 0L) 0L else android.os.SystemClock.elapsedRealtime() - leftAt
            joined.values.forEach { it.foreground(away) }
            nudgeAll(false)
            _workspace.value?.resumePresence()
        }

        override fun onStop(owner: LifecycleOwner) {
            inFront = false
            leftAt = android.os.SystemClock.elapsedRealtime()
            DevicePush.away.value = true
            joined.values.forEach { it.background(it === _workspace.value) }
            _workspace.value?.away()
        }
    }

    private val _wakeOnOpen = MutableStateFlow(true)
    /** Whether opening OpenBot wakes the current place when it's a sleeping Cloud. */
    val wakeOnOpen: StateFlow<Boolean> = _wakeOnOpen
    private var wakeSetting: Job? = null

    fun setWakeOnOpen(on: Boolean) {
        val id = _workspace.value?.saved?.place?.id ?: return
        viewModelScope.launch { settings.setWakeOnOpen(id, on) }
    }

    /** How this workspace's home is arranged on this phone. */
    fun homeLayout(placeId: String): Flow<HomeLayout> = settings.homeLayout(placeId)
    fun saveHomeLayout(placeId: String, layout: HomeLayout) {
        viewModelScope.launch { settings.setHomeLayout(placeId, layout) }
    }

    /** The home's folder order for [placeId], as this phone keeps it. */
    fun folderOrder(placeId: String): Flow<List<String>> = settings.folderOrder(placeId)

    /**
     * Reads the person's synced folder order (`openbot.sidebarSectionOrder.v1`, the one the desktop sidebar keeps) and
     * keeps it on the phone. A workspace that keeps no synced preferences for this session (403 or 404) leaves the phone's
     * own order as it is.
     */
    suspend fun pullFolderOrder(ws: Workspace) {
        val client = ws.client ?: return
        val placeId = ws.saved.place.id
        val prefs = runCatching { client.syncedPrefs() }.getOrNull() ?: return
        val (value, _) = FolderOrder.fromPrefs(prefs) ?: return
        val names = FolderOrder.names(value)
        settings.saveFolderOrderSynced(placeId, value)
        if (names.isNotEmpty()) settings.saveFolderOrder(placeId, names)
    }

    /** Keeps [names] as the folder order on this phone at once, then on the workspace where it keeps one, so the desktop follows. */
    fun saveFolderOrder(ws: Workspace, names: List<String>) {
        val placeId = ws.saved.place.id
        viewModelScope.launch {
            settings.saveFolderOrder(placeId, names)
            val client = ws.client ?: return@launch
            val value = FolderOrder.synced(settings.folderOrderSynced(placeId), names)
            val kept = runCatching { client.putSyncedPref(FolderOrder.PREF, value, System.currentTimeMillis()) }.getOrNull()
            if (kept == true) settings.saveFolderOrderSynced(placeId, value)
        }
    }

    init {
        StayConnected.appOpen.value = true
        NoticeAction.handler = { scope, thread, text ->
            val ws = joined[scope]
            val room = thread.startsWith("CHANNEL:")
            val id = thread.substringAfter(':')
            val link = ws?.state?.value?.link
            when {
                ws == null || link is bot.openbot.nativeapp.data.Link.SignedOut || link is bot.openbot.nativeapp.data.Link.Removed -> false
                // A reply waits in the outbox when the link is down. Stopping only makes sense while it is up.
                text != null -> { ws.send(id.takeUnless { room }, id.takeIf { room }, thread, text); true }
                link is bot.openbot.nativeapp.data.Link.Online -> { ws.interrupt(id.takeUnless { room }, id.takeIf { room }, thread); true }
                else -> false
            }
        }
        runCatching { connectivity?.registerDefaultNetworkCallback(network) }
        ProcessLifecycleOwner.get().lifecycle.addObserver(foreground)
        watchNotices(application)
        watchTurns(application)
        watchShareTargets(application)
        loadVault()
    }

    fun loadVault(reset: Boolean = false) {
        if (loadingVault || _vault.value != null) return
        loadingVault = true
        vaultUnavailable.value = false
        viewModelScope.launch {
            val contents = try {
                if (reset) vault.reset()
                vault.read()
            } catch (_: java.io.IOException) {
                vaultUnavailable.value = true
                return@launch
            } finally { loadingVault = false }
            _vault.value = contents
            if (!openBotActive) {
                applicationContextCleanup()
                if (contents.places.isNotEmpty()) Push.start(getApplication())
            }
            if (!openBotActive && contents.places.isNotEmpty()) accounts.restore(contents.account)
            if (!openBotActive && Push.configured && contents.places.isNotEmpty()) launch { Push.fetchToken(getApplication()) }
            launch { accounts.state.map { it.clouds }.distinctUntilChanged().drop(1).collect { _workspace.value?.retry() } }
            contents.places.firstOrNull { it.place.id == contents.active }?.let(::activate)
                ?: contents.places.firstOrNull()?.let(::activate)
        }
    }

    private fun applicationContextCleanup() {
        val context = getApplication<Application>()
        context.scheduleRefresh(false)
        context.publishWidgets(null, null, false)
        DevicePush.token.value = null
    }


    private fun nudgeAll(changed: Boolean) {
        joined.values.forEach { it.nudge(changed) }
        _workspace.value?.takeUnless { it.isOpenBot }?.nudge(changed)
    }

    private fun join(saved: SavedPlace): Workspace {
        val id = saved.place.id
        joined[id]?.let { return it }
        val ws = Workspace(viewModelScope, saved) {}
        joined[id] = ws
        val encoded = _vault.value?.sessions?.get(id)
        viewModelScope.launch {
            try {
                var record = withContext(Dispatchers.Default) { restoreSession(id, checkNotNull(encoded)) }
                if (joined[id] !== ws) return@launch
                if (record.needsPushKey && DevicePush.configured) {
                    val upgraded = record.withPushKey()
                    val updated = withContext(Dispatchers.Default) { upgraded.encode() }
                    val next = save { v ->
                        if (v.sessions[id] == encoded) v.copy(sessions = v.sessions + (id to updated)) else v
                    }
                    if (next?.sessions?.get(id) == updated) record = upgraded
                }
                if (joined[id] === ws) {
                    ws.startOpenBot(getApplication(), record, revoked = {
                        if (joined[id] === ws) _problems.tryEmit("You were signed out of ${saved.shown}. Sign in again to keep using it.")
                    }) { next -> if (joined[id] === ws) rekey(saved, encoded, next) }
                    if (!inFront) ws.background(_workspace.value === ws)
                    ws.selectMobile(_workspace.value === ws)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) {
                if (joined[id] === ws) {
                    ws.unreadable()
                    _problems.tryEmit("Unable to restore OpenBot. Forget this server and pair again.")
                }
            }
        }
        return ws
    }

    /** The server's old key signed for its new one. Keep the pairing, and connect again with the new key. */
    private fun rekey(saved: SavedPlace, previous: String?, next: io.github.ichiro786.openbotnative.data.openbot.StoredSession) {
        val id = saved.place.id
        viewModelScope.launch {
            val encoded = withContext(Dispatchers.Default) { next.encode() }
            val kept = save { v -> if (v.sessions[id] == previous) v.copy(sessions = v.sessions + (id to encoded)) else v }
            if (kept?.sessions?.get(id) != encoded) return@launch
            val old = joined.remove(id)
            old?.stop()
            if (_workspace.value === old) activate(saved) else join(saved)
        }
    }

    private fun activate(saved: SavedPlace) {
        pushRegistration?.cancel()
        _workspace.value?.let { old ->
            if (old.isOpenBot) {
                old.present(null)
                old.selectMobile(false)
            } else old.stop()
        }
        wakeSetting?.cancel()
        val id = saved.place.id
        accountPhoto?.cancel()
        mobileAccount.value = null
        if (saved.place.transport == "openbot" || openBotActive) {
            Push.activeId = null
            val ws = join(saved)
            _workspace.value = ws
            ws.selectMobile(true)
            _vault.value?.places?.filter { it.place.transport == "openbot" }?.forEach { join(it) }
            wakeSetting = viewModelScope.launch {
                if (_vault.value?.active != id) save { it.copy(active = id) }
                val encoded = _vault.value?.sessions?.get(id)
                val account = withContext(Dispatchers.Default) {
                    runCatching { restoreSession(id, checkNotNull(encoded)).account }.getOrNull()
                }
                if (account != null && _workspace.value === ws) showMobileAccount(ws, account)
            }
            return
        }
        val workspace = Workspace(
            viewModelScope,
            saved,
            store = SealedPlaceStore(getApplication(), id),
            wakeOnOpen = { _wakeOnOpen.value },
            foreground = { inFront },
            account = accounts.cloudAccount { _workspace.value?.saved?.place?.takeIf { it.id == id } ?: saved.place },
            instabox = instabox,
            pinIdentity = { identity ->
                try {
                    save { it.pinIdentity(saved, identity) } ?: throw bot.openbot.nativeapp.protocol.SealTrustError()
                } catch (change: bot.openbot.nativeapp.data.IdentityChange) {
                    throw bot.openbot.nativeapp.data.VerifyIdentity(saved.shown, change) {
                        if (_workspace.value?.saved?.place?.id != id) throw bot.openbot.nativeapp.protocol.SealTrustError()
                        save { it.replaceIdentity(saved, change) } ?: throw bot.openbot.nativeapp.protocol.SealTrustError()
                    }
                }
            },
        ) { updated ->
            save { v -> v.copy(places = v.places.map { if (it.place.id == updated.place.id && it.token == updated.token) it.copy(place = updated.place) else it }) }
        }
        Push.activeId = id
        _workspace.value = workspace
        wakeSetting = viewModelScope.launch {
            val setting = settings.wakeOnOpen(id)
            _wakeOnOpen.value = setting.first()
            workspace.start()
            setting.collect { _wakeOnOpen.value = it }
        }
        viewModelScope.launch { save { it.copy(active = saved.place.id) } }
        roomNames?.cancel()
        roomNames = viewModelScope.launch {
            workspace.state.collect { s -> bot.openbot.nativeapp.data.NoticeRules.rememberRooms(s.rooms.associate { it.id to it.name }) }
        }
        pushRegistration?.cancel()
        if (Push.configured) pushRegistration = viewModelScope.launch { registerPush(workspace) }
    }

    val pushStatus = MutableStateFlow("Waiting for the workspace")
    private var pushRegistration: kotlinx.coroutines.Job? = null
    private var roomNames: kotlinx.coroutines.Job? = null

    /**
     * Each time the workspace comes online, and whenever Firebase refreshes the token, tells it where this phone's
     * pushes go. Only in a build with a Firebase app (Push.configured); a refusal is left for the next time.
     */
    private suspend fun registerPush(workspace: Workspace) {
        val app = getApplication<Application>()
        kotlinx.coroutines.flow.combine(
            workspace.state.map { it.link is bot.openbot.nativeapp.data.Link.Online }.distinctUntilChanged(),
            Push.token,
        ) { online, token -> online to token }.collect { (online, token) ->
            pushStatus.value = if (online) "Registering this phone…" else "Waiting for the workspace"
            if (!online) return@collect
            val current = token ?: Push.fetchToken(app) ?: run {
                pushStatus.value = "Firebase registration failed. Reconnect to retry."
                return@collect
            }
            if (token == null) return@collect // fetchToken set it; the next emission registers
            val delivering = runCatching {
                workspace.client?.let { Push.register(vault, workspace.saved, current, it) }
            }.getOrNull()
            if (workspace === _workspace.value) pushStatus.value = when (delivering) {
                true -> "Registered. The workspace can send notifications."
                false -> "Registered, but the workspace sender isn’t configured."
                null -> "Workspace registration failed. Reconnect to retry."
            }
        }
    }

    /** A vault change; one that cannot be written is said instead of crashing the app, and the pairings stay as they were. */
    private suspend fun save(change: (VaultContents) -> VaultContents): VaultContents? =
        try { vault.update(change).also { _vault.value = it } } catch (e: java.io.IOException) { _problems.tryEmit("This phone couldn't save that. Try again."); null }

    /** The phone's own voice-call setup (a Gemini key), or null when calls aren't set up on this phone. */
    val voiceCall: StateFlow<bot.openbot.nativeapp.data.VoiceCallConfig?> =
        _vault.map { it?.voiceCall }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)

    suspend fun saveVoiceCall(config: bot.openbot.nativeapp.data.VoiceCallConfig?): Boolean =
        save { it.copy(voiceCall = config) } != null

    internal val speech: StateFlow<bot.openbot.nativeapp.data.SpeechConfig> =
        _vault.map { it?.speech ?: bot.openbot.nativeapp.data.SpeechConfig() }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, bot.openbot.nativeapp.data.SpeechConfig())

    internal suspend fun saveSpeech(change: (bot.openbot.nativeapp.data.SpeechConfig) -> bot.openbot.nativeapp.data.SpeechConfig): Boolean =
        save { it.copy(speech = change(it.speech ?: bot.openbot.nativeapp.data.SpeechConfig())) } != null

    private val _problems = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** One-line problems the app says once, in a snackbar. */
    val problems = _problems.asSharedFlow()

    fun signInEmail(email: String) { if (!openBotActive) accounts.emailStart(email) }
    fun signInCode(code: String) { if (!openBotActive) accounts.emailVerify(code) }
    fun signInPhoneCode(code: String) { if (!openBotActive) accounts.phoneCode(code) }
    fun dismissSignIn() = accounts.dismiss()
    fun signOut() {
        if (openBotActive) _workspace.value?.saved?.place?.id?.let(::forget) else accounts.signOut()
    }
    internal suspend fun <T> mobileRequest(ws: Workspace, action: (AccountSession) -> T): T {
        check(ws.isOpenBot && _workspace.value === ws)
        val id = ws.saved.place.id
        val encoded = checkNotNull(_vault.value?.sessions?.get(id))
        val result = withContext(Dispatchers.IO) { action(decodeStoredSession(encoded)) }
        check(_workspace.value === ws && _vault.value?.sessions?.get(id) == encoded)
        return result
    }

    private fun showMobileAccount(ws: Workspace, session: AccountSession) {
        val profile = session.user.accountProfile(session.api)
        val previous = mobileAccount.value
        val url = profile.avatarUrl
        val retained = previous?.photo?.takeIf { previous.profile?.avatarUrl == url }
        mobileAccount.value = AccountState(profile = profile, photo = retained, server = ws.saved.shown)
        accountPhoto?.cancel()
        if (url != null && retained == null) accountPhoto = viewModelScope.launch {
            val photo = accountClient.loadAccountPhoto(url)
            val current = mobileAccount.value
            if (_workspace.value === ws && current?.profile == profile) {
                mobileAccount.value = current.copy(photo = photo)
            }
        }
    }

    internal suspend fun refreshProfile(ws: Workspace, name: String? = null) {
        val session = mobileRequest(ws) { MobileAccount().profile(it, name) }
        val id = ws.saved.place.id
        val previous = checkNotNull(_vault.value?.sessions?.get(id))
        val updated = withContext(Dispatchers.Default) { restoreSession(id, previous).withProfile(session).encode() }
        if (updated != previous) {
            val saved = save { vault ->
                if (vault.sessions[id] == previous) vault.copy(sessions = vault.sessions + (id to updated)) else vault
            }
            check(saved?.sessions?.get(id) == updated)
        }
        if (_workspace.value === ws) showMobileAccount(ws, session)
    }

    fun refreshAccount() { if (!openBotActive) viewModelScope.launch { accounts.refresh() } }

    /** Opens a provider's sign-in in the browser; the deep link back ends it. */
    fun signInWith(provider: String, open: (String) -> Unit) {
        if (openBotActive) return
        viewModelScope.launch {
            val url = try { accounts.providerStart(provider) } catch (e: java.io.IOException) { _problems.tryEmit("This phone couldn't start the sign-in."); return@launch }
            runCatching { open(url) }.onFailure { accounts.dismiss(); _problems.tryEmit("No browser could open the sign-in.") }
        }
    }

    /** What this phone calls a workspace; blank goes back to the workspace's own name. Nothing is sent to it. */
    fun rename(placeId: String, name: String) {
        val clean = name.trim().take(40).ifEmpty { null }
        viewModelScope.launch {
            _workspace.value?.takeIf { it.saved.place.id == placeId }?.renamed(clean)
            save { v -> v.copy(places = v.places.map { if (it.place.id == placeId) it.copy(name = clean) else it }) }
        }
    }

    /** Links an InstaBox machine to a workspace on this phone, or unlinks it with null; the key stays in the sealed vault. */
    suspend fun linkInstaBox(placeId: String, link: InstaBoxLink?): Boolean {
        if (openBotActive) return false
        val saved = save { v -> v.copy(places = v.places.map { if (it.place.id == placeId) it.copy(instabox = link) else it }) }
        if (saved?.places?.none { it.place.id == placeId } != false) return false
        _workspace.value?.takeIf { it.saved.place.id == placeId }?.relink(link)
        return true
    }

    fun assist() {
        viewModelScope.launch {
            val ws = kotlinx.coroutines.withTimeoutOrNull(15_000) { workspace.filterNotNull().first() } ?: return@launch
            val id = ws.saved.place.id
            val chief = getApplication<Application>().widgets().getString("chief:$id", null)
            if (chief != null && kotlinx.coroutines.withTimeoutOrNull(15_000) { ws.state.first { it.loaded }.bots.any { it.id == chief && !it.hidden } } == true &&
                workspace.value === ws) _open.tryEmit(OpenTarget(botId = chief, environmentId = id))
        }
    }

    fun switchTo(placeId: String) {
        val saved = _vault.value?.places?.firstOrNull { it.place.id == placeId } ?: return
        if (_workspace.value?.saved?.place?.id == placeId) return
        activate(saved)
    }

    fun unavailableLink() {
        opened()
        _problems.tryEmit("This conversation isn’t available in the paired workspaces.")
    }

    class LinkPrompt(val slack: Boolean, val accept: (Workspace?) -> Unit)
    val linkPrompt = MutableStateFlow<LinkPrompt?>(null)

    internal fun platformAction(intent: android.content.Intent): Boolean {
        val action = intent.action?.takeIf { it.startsWith(ACTION) }?.removePrefix(ACTION) ?: return false
        val parts = intent.data?.pathSegments
        if (action == "OPEN" && parts != null && parts.size in 2..3 && intent.data?.scheme == "openbot-panel") {
            _open.tryEmit(OpenTarget(environmentId = parts[0].takeUnless { it == "-" }, panelTarget = parts[1], task = parts.getOrNull(2)))
        } else if (action in setOf("NEW", "NEEDS", "ROUTINES")) {
            _open.tryEmit(OpenTarget(panelTarget = action))
        }
        return true
    }

    /** An invitation that was opened, scanned or pasted, until the person joins or closes it. */
    val invite = MutableStateFlow<bot.openbot.nativeapp.protocol.openbot.InviteLink?>(null)

    fun handleLink(text: String, external: Boolean = false): Boolean {
        bot.openbot.nativeapp.protocol.openbot.InviteLink.parse(text)?.let {
            invite.value = it
            return true
        }
        if (io.github.ichiro786.openbotnative.data.openbot.templateLink(text) != null) {
            _open.tryEmit(OpenTarget(installUrl = text))
            return true
        }
        if (text.trim().startsWith("openbot:", true)) {
            val input = Links.readScanned(text)
            if (input is Scanned.OpenBot) pairingInput(input, external = external)
            else session.begin(PairState.Failed(PairFailure.Invalid))
            return true
        }
        if (openBotActive && (text.startsWith(AccountClient.REDIRECT) || text.startsWith("openbot-native://signin"))) return true
        if (external && (linkPrompt.value != null || !pair.value.editing) && Links.readScanned(text) != null) return true
        if (text.startsWith(AccountClient.REDIRECT)) {
            accounts.providerFinish(text)
            return true
        }
        Links.parseOpenLink(text)?.let { target ->
            _open.tryEmit(OpenTarget(target["bot"], target["group"], target["thread"], environmentId = target["env"]))
            return true
        }
        DeepLinks.parse(text)?.let { dl ->
            when (dl) {
                is DeepLinkTarget.OpenBot -> _open.tryEmit(OpenTarget(botId = dl.botId, threadId = dl.threadId))
                is DeepLinkTarget.OpenThread -> _open.tryEmit(OpenTarget(dl.botId, dl.roomId, dl.threadId))
                is DeepLinkTarget.OpenPlugin -> _open.tryEmit(OpenTarget(pluginId = dl.appId))
                is DeepLinkTarget.InstallGithub -> _open.tryEmit(OpenTarget(installUrl = dl.url))
                DeepLinkTarget.CloudAccount -> _open.tryEmit(OpenTarget(openAccount = true))
                is DeepLinkTarget.SlackOAuth -> if (linkPrompt.value == null && pair.value.editing) linkPrompt.value = LinkPrompt(true) { ws ->
                    viewModelScope.launch {
                        val ok = runCatching { checkNotNull(ws?.client).exchangeSlack(dl) }.isSuccess
                        _problems.emit(if (ok) "Slack connected" else "Slack couldn’t connect. Restart from the original workspace.")
                    }
                }
            }
            return true
        }
        val scanned = Links.readScanned(text) ?: return false
        if (scanned is Scanned.SignIn && scanned.code != null && !scanned.preview) {
            if (openBotActive) return true
            if (external) linkPrompt.value = LinkPrompt(false) { accounts.phoneCode(requireNotNull(scanned.code)) }
            else accounts.phoneCode(requireNotNull(scanned.code))
        } else pairingInput(scanned, external = external)
        return true
    }

    fun pairingInput(input: Scanned, paste: Boolean = false, external: Boolean = false) {
        if (linkPrompt.value != null) return
        if (input is Scanned.OpenBot) {
            if (input.pairing.binding == null) session.begin(PairState.Failed(PairFailure.Invalid))
            else session.begin(PairState.Review(input, external))
            return
        }
        if (openBotActive) {
            session.begin(PairState.Failed(PairFailure.Invalid))
            return
        }
        when (input) {
            Scanned.Store -> session.begin(PairState.Failed(PairFailure.StoreQr))
            Scanned.NewerApp -> session.begin(PairState.Failed(PairFailure.NewerApp))
            is Scanned.SignIn -> session.begin(PairState.Failed(PairFailure.SignIn, input))
            else -> {
                val review = PairState.Review(input, external, paste = paste)
                if (!session.begin(review)) return
                if (!paste && !external && !(input is Scanned.Code && input.origin != null) &&
                    replacements(review, _vault.value?.places.orEmpty()).isEmpty()) acceptPair(review, emptyList())
            }
        }
    }

    private fun removed(saved: SavedPlace): Boolean {
        val ws = _workspace.value ?: return false
        return ws.saved.place.id == saved.place.id && ws.state.value.link == bot.openbot.nativeapp.data.Link.Removed
    }

    fun replacements(review: PairState.Review, places: List<SavedPlace>): List<SavedPlace> {
        val env = review.candidate?.place?.environmentId ?: (review.input as? Scanned.Pair)?.payload?.workspace?.environmentId
        return places.filter { (it.place.environmentId == env || it.place.id == review.candidate?.place?.id) && !removed(it) }
    }

    fun resetPairing(expected: PairState = pair.value) {
        if (!session.reset(expected)) return
        pairing?.cancel()
        if (expected is PairState.Review) expected.candidate?.let(::discardCandidate)
    }

    private fun discardCandidate(saved: SavedPlace) {
        val id = saved.place.deviceId ?: return
        if (_vault.value?.places.orEmpty().any { it.place.deviceId == id || it.token == saved.token }) return
        viewModelScope.launch {
            try {
                val connector = bot.openbot.nativeapp.protocol.Connector(saved.place, saved.token, saved.relay)
                val route = connector.candidates().firstOrNull { Pairing.routeKey(it) == saved.place.lastRoute } ?: return@launch
                connector.transport(route).use { transport ->
                    bot.openbot.nativeapp.protocol.WorkspaceClient(transport).forgetDevice(id)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best effort when the newly paired device is already offline.
            }
        }
    }

    private fun deviceName(): String =
        Global.getString(getApplication<Application>().contentResolver, Global.DEVICE_NAME) ?: "${Build.MANUFACTURER} ${Build.MODEL}"

    private fun device(install: String) = DeviceInfo(
        name = deviceName(),
        app = "native-${BuildConfig.VERSION_NAME}",
        install = install,
    )

    fun acceptPair(request: PairState.Review, approved: List<SavedPlace>) {
        val input = request.input
        if (input is Scanned.OpenBot) return acceptOpenBot(request, input)
        if (openBotActive) {
            session.advance(request,PairState.Failed(PairFailure.Invalid))
            return
        }
        val work = PairState.Working(when (input) {
            is Scanned.Pair -> "Joining ${input.payload.workspace.name}"
            is Scanned.Code -> input.origin?.let { "Joining $it" } ?: "Looking up the code"
            else -> return
        })
        if (!session.advance(request, work)) return
        pairing = viewModelScope.launch {
            var stage: PairState = work
            var storage = false
            try {
                if (session.lookup(work, request) { Pairing.resolveTypedCode(it) }) return@launch
                storage = true
                val contents = vault.read()
                storage = false
                val saved = request.candidate ?: join(input, contents)
                val review = PairState.Review(input, request.external, saved)
                val conflicts = replacements(review, contents.places)
                if (!session.afterJoin(work, review, conflicts, approved, ::discardCandidate)) return@launch
                stage = PairState.Saving
                storage = true
                val allowed = contents.places.filter { removed(it) || it in conflicts }
                val result = save { it.withPairing(saved, allowed) }
                if (result == null) {
                    session.advance(stage, PairState.StorageError)
                    return@launch
                }
                activate(saved)
                session.advance(stage, PairState.Done)
            } catch (e: PairException) {
                session.advance(stage, PairState.Failed(e.failure, input))
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                session.advance(stage, PairState.Failed(PairFailure.Unreachable, input))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                session.advance(stage, if (storage) PairState.StorageError else
                    PairState.Failed(if (e is java.io.IOException) PairFailure.Unreachable else PairFailure.Invalid, input))
            }
        }
    }

    // v0.92 mobileSessionStatements revokes all other sessions for the same user/device.
    // Each independently removable server credential needs its own device identity.
    private fun mobileDeviceId() = java.util.UUID.randomUUID().toString()

    internal suspend fun verifyEmail(auth: EmailAuth, challenge: EmailChallenge, code: String): EmailSession {
        val contents = vault.read()
        check(contents.places.all { it.place.transport == "openbot" } && contents.account == null)
        var pending: EmailSession? = null
        try {
            return withContext(Dispatchers.IO) {
                auth.verify(challenge, code, mobileDeviceId(), deviceName()).also { pending = it }
            }.also { pending = null }
        } finally {
            pending?.let { revokeMobile(it) }
        }
    }

    internal fun discardLogin(login: EmailSession) {
        viewModelScope.launch { revokeMobile(login) }
    }

    private suspend fun revokeMobile(account: MobileCredential) = withContext(NonCancellable + Dispatchers.IO) {
        try {
            MobileAccount(timeoutMillis = 10_000).revoke(account)
        } catch (_: Exception) {
            _problems.tryEmit("OpenBot could not confirm remote sign-out. Check devices on the host.")
        }
    }

    private fun acceptOpenBot(review: PairState.Review, input: Scanned.OpenBot) {
        val work = PairState.Working("Verifying OpenBot host")
        if (!session.advance(review,work)) return
        connectMobile(work) {
            MobileAccount().redeem(input.pairing, mobileDeviceId(), deviceName())
        }
    }

    internal fun selectServer(login: EmailSession, host: RemoteHost): Boolean {
        val work = PairState.Working("Connecting to OpenBot")
        if (!session.begin(work)) return false
        connectMobile(work, login, host) { login.bind(host) }
        return true
    }

    private fun connectMobile(
        work: PairState.Working,
        login: EmailSession? = null,
        selected: RemoteHost? = null,
        accountForHost: () -> AccountSession,
    ) {
        pairing = viewModelScope.launch {
            var uncommitted: MobileCredential? = login
            try {
                val contents = vault.update { it }
                if (contents.places.any { it.place.transport != "openbot" } || contents.account != null) {
                    session.advance(work,PairState.Failed(PairFailure.Unsupported))
                    return@launch
                }
                val record = withContext(Dispatchers.IO) {
                    var found: RemoteHost? = selected
                    pairOpenBot({
                        val account = accountForHost().also { uncommitted = it }
                        val host = found ?: RemoteDirectory(account).listHosts().singleOrNull { it.hostId == account.binding.hostId }
                            ?: throw TransportError.IdentityMismatch()
                        found = host
                        // An older code can carry the key from before a signed change.
                        account.follow(host)
                    }) { checkNotNull(found).let { HostKey(it.hostId, it.name, it.devicePublicKey) } }
                }
                val id = record.id
                val saved = SavedPlace(Place(id, id, record.host.name, "OpenBot", "openbot",
                    addedAt = System.currentTimeMillis()), "")
                val previous = contents.sessions[id]
                if (login != null && previous != null && decodeStoredSession(previous).binding != record.account.binding) {
                    throw TransportError.IdentityMismatch()
                }
                val savedHere = session.saveMobile(work) {
                    withContext(NonCancellable) {
                        val result = save { v ->
                            check(v.places.all { it.place.transport == "openbot" } && v.account == null)
                            check(v.sessions[id] == previous)
                            v.copy(places = v.places.filterNot { it.place.id == id } + saved, active = id,
                                sessions = v.sessions + (id to record.encode()), autofill = v.autofill.filterKeys { !it.startsWith("$id:") }, pendingSignIn = null)
                        }
                        if (result != null) {
                            uncommitted = null
                            joined.remove(id)?.stop()
                            activate(saved)
                        }
                        result != null
                    }
                }
                if (savedHere && previous != null) {
                    runCatching { decodeStoredSession(previous) }.getOrNull()
                        ?.takeUnless { it.sessionToken == record.account.sessionToken }?.let { revokeMobile(it) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = when (e) {
                    is TransportError.IdentityMismatch -> PairFailure.Mismatch
                    is TransportError.Network -> PairFailure.Unreachable
                    is TransportError.ExpiredTicket -> PairFailure.Expired
                    is TransportError.Http -> if (e.status == 429) PairFailure.Limited else PairFailure.Refused
                    else -> PairFailure.Invalid
                }
                if (e is java.io.IOException && e !is TransportError) session.advance(work, PairState.StorageError)
                else session.advance(work, PairState.Failed(failure))
            } finally {
                uncommitted?.let { revokeMobile(it) }
            }
        }
    }

    private suspend fun join(input: Scanned, contents: VaultContents): SavedPlace {
        if (input is Scanned.Code && input.origin != null) {
            val origin = requireNotNull(input.origin)
            val attemptId = Codec.sha256hex("$origin\u0000${input.code}").take(32)
            val paired = Pairing.redeemCode(origin, input.code, attemptId, device(contents.install).name)
            return SavedPlace(paired.place, paired.token, null)
        }
        val payload = when (input) {
            is Scanned.Pair -> input.payload
            is Scanned.Code -> Pairing.resolveTypedCode(input.code)
            else -> throw PairException(PairFailure.Invalid)
        }
        if (payload.grant.issuedAt == null && payload.grant.expiresAt < System.currentTimeMillis()) throw PairException(PairFailure.Expired)
        val attemptId = Codec.sha256hex("grant:${payload.grant.id}").take(32)
        val keys = if (payload.via.any { it is Route.Relay }) attemptKeys.getOrPut(attemptId) { Vault.newRelaySecrets() } else null
        val paired = Pairing.redeem(payload, attemptId, device(contents.install), keys)
        return SavedPlace(paired.place, paired.token, paired.relay)
    }

    /** Forgets a place on this phone, telling the workspace first when it can still be reached. */
    fun forget(placeId: String) {
        drafts.keys.removeAll { it.startsWith("${placeId.length}:$placeId|") }
        viewModelScope.launch {
            val current = _workspace.value
            val saved = _vault.value?.places?.find { it.place.id == placeId } ?: return@launch
            if (saved.place.transport == "openbot") {
                val expected = _vault.value?.sessions?.get(placeId)
                save { v ->
                    check(v.sessions[placeId] == expected)
                    v.copy(sessions = v.sessions.revoke(placeId), autofill = v.autofill.filterKeys { !it.startsWith("$placeId:") }, places = v.places.filterNot { it.place.id == placeId },
                        active = v.active?.takeUnless { it == placeId })
                } ?: return@launch
                val context = getApplication<Application>()
                context.clearNotices(placeId)
                context.widgets().edit().remove("seen:$placeId").remove("preview:$placeId").remove("push:$placeId").remove("chief:$placeId")
                    .remove("level:$placeId").remove("sound:$placeId").remove("alerted:$placeId").apply()
                DevicePush.keepRules(context, placeId, null)
                val removed = joined.remove(placeId)
                if (removed != null) {
                    try { removed.unregisterMobile() } finally { removed.stop() }
                }
                if (removed != null && _workspace.value === removed) {
                    wakeSetting?.cancel()
                    _workspace.value = null
                    mobileAccount.value = null
                    _vault.value?.places?.firstOrNull()?.let(::activate)
                    if (_vault.value?.sessions.isNullOrEmpty()) applicationContextCleanup()
                }
                runCatching { SealedPlaceStore(context, placeId).clear() }
                runCatching { settings.forgetPlace(placeId) }
                expected?.let { runCatching { decodeStoredSession(it) }.getOrNull() }?.let { revokeMobile(it) }
                return@launch
            }
            val linked = current?.takeIf { it.saved.place.id == placeId }?.client
            val hadPush = Push.configured || _vault.value?.pushPrivateKey != null
            if (current?.saved?.place?.id == placeId) {
                pushRegistration?.cancel()
                if (hadPush && linked != null) runCatching { Push.unregister(saved, linked) }
                val deviceId = current.saved.place.deviceId
                runCatching { if (deviceId != null) current.client?.forgetDevice(deviceId) }
                runCatching { (current.client?.transport as? bot.openbot.nativeapp.protocol.RelayChannel)?.forget() }
                current.stop()
                if (current === _workspace.value) { _workspace.value = null; Push.activeId = null }
            }
            runCatching { SealedPlaceStore(getApplication(), placeId).clear() }
            runCatching { settings.forgetPlace(placeId) }
            val next = save { v -> v.copy(places = v.places.filterNot { it.place.id == placeId }, active = if (v.active == placeId) null else v.active) } ?: return@launch
            if (_workspace.value == null) next.places.firstOrNull()?.let(::activate)
            if (hadPush && linked == null) runCatching { Push.unregister(saved, null) }
        }
    }

    override fun onCleared() {
        NoticeAction.handler = null
        StayConnected.appOpen.value = false
        Push.activeId = null
        runCatching { connectivity?.unregisterNetworkCallback(network) }
        ProcessLifecycleOwner.get().lifecycle.removeObserver(foreground)
        joined.values.forEach { it.stop() }
        joined.clear()
        _workspace.value?.takeUnless { it.isOpenBot }?.stop()
    }
}

/** A loss followed by availability is a handoff even if no two networks overlap. */
internal class NetworkChanges<T : Any> {
    private var current: T? = null
    private var seen = false
    fun available(network: T): Boolean {
        val changed = seen && current != network
        current = network
        seen = true
        return changed
    }
    fun lost(network: T) {
        if (network == current) current = null
    }
}
