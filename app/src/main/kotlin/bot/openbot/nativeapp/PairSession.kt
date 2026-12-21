package bot.openbot.nativeapp

import bot.openbot.nativeapp.data.SavedPlace
import bot.openbot.nativeapp.data.VaultContents
import bot.openbot.nativeapp.protocol.LinkPayload
import bot.openbot.nativeapp.protocol.PairFailure
import bot.openbot.nativeapp.protocol.Scanned
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface PairState {
    data object Idle : PairState
    class Review(val input: Scanned, val external: Boolean, val candidate: SavedPlace? = null, paste: Boolean = false) : PairState {
        val lookupCode = if ((paste || external) && candidate == null && input is Scanned.Code && input.origin == null)
            input.code else null
    }
    class Working(val label: String) : PairState
    data object Saving : PairState
    data object Done : PairState
    data object StorageError : PairState
    class Failed(val failure: PairFailure, val input: Scanned? = null) : PairState

    val editing get() = this is Idle || this is Failed || this is StorageError
}

// Identity of Review and Working binds callbacks to exactly one request.
internal class PairSession {
    private val current = MutableStateFlow<PairState>(PairState.Idle)
    val state: StateFlow<PairState> = current

    fun begin(next: PairState): Boolean {
        val old = current.value
        return old.editing && advance(old, next)
    }

    suspend fun lookup(work: PairState.Working, request: PairState.Review, resolve: suspend (String) -> LinkPayload): Boolean {
        val code = request.lookupCode ?: return false
        val payload = resolve(code)
        advance(work, PairState.Review(Scanned.Pair(payload), request.external))
        return true
    }

    suspend fun saveMobile(work: PairState.Working, persist: suspend () -> Boolean): Boolean {
        if (!currentCoroutineContext().isActive || !advance(work, PairState.Saving)) return false
        val saved = try {
            persist()
        } catch (e: Exception) {
            advance(PairState.Saving, PairState.StorageError)
            throw e
        }
        advance(PairState.Saving, if (saved) PairState.Done else PairState.StorageError)
        return saved
    }

    suspend fun afterJoin(
        work: PairState.Working,
        review: PairState.Review,
        conflicts: List<SavedPlace>,
        approved: List<SavedPlace>,
        discard: (SavedPlace) -> Unit,
    ): Boolean {
        val needsApproval = conflicts.any { old -> approved.none { it.place.id == old.place.id && it.token == old.token } }
        val next = if (needsApproval) review else PairState.Saving
        if (!currentCoroutineContext().isActive || !advance(work, next)) {
            discard(requireNotNull(review.candidate))
            return false
        }
        return !needsApproval
    }

    fun advance(old: PairState, next: PairState) = current.compareAndSet(old, next)
    fun reset(old: PairState) = old !is PairState.Saving && advance(old, PairState.Idle)
}

// Recheck under the vault lock. A place may have been re-paired since the sheet was shown.
internal fun VaultContents.withPairing(saved: SavedPlace, allowed: List<SavedPlace>): VaultContents {
    val others = places.filterNot { old ->
        val matches = old.place.environmentId == saved.place.environmentId || old.place.id == saved.place.id
        if (matches) check(allowed.any { it.place.id == old.place.id && it.token == old.token })
        matches
    }
    return copy(places = others + saved, active = saved.place.id)
}
