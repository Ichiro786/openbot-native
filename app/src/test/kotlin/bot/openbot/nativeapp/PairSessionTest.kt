package bot.openbot.nativeapp

import bot.openbot.nativeapp.data.SavedPlace
import bot.openbot.nativeapp.data.VaultContents
import bot.openbot.nativeapp.protocol.Place
import bot.openbot.nativeapp.protocol.Scanned
import bot.openbot.nativeapp.protocol.Grant
import bot.openbot.nativeapp.protocol.LinkPayload
import bot.openbot.nativeapp.protocol.Route
import bot.openbot.nativeapp.protocol.Workspace
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test

class PairSessionTest {
    @Test fun mobileReviewSavesOnlyCurrentAttempt() = runBlocking {
        val state = PairSession()
        val input = Scanned.OpenBot(bot.openbot.nativeapp.protocol.openbot.Pairing("https://example.org", "T".repeat(32)))
        val review = PairState.Review(input, true)
        val work = PairState.Working("Verifying")
        check(state.begin(review) && state.advance(review, work))
        check(state.reset(work))
        check(!state.saveMobile(work) { error("stale") })
        check(state.begin(review) && state.advance(review, work))
        check(!state.saveMobile(work) { false })
        check(state.state.value == PairState.StorageError)
        check(state.begin(review) && state.advance(review, work))
        check(state.saveMobile(work) {
            check(!state.reset(PairState.Saving))
            true
        })
        check(state.state.value == PairState.Done)
    }

    @Test fun pastedAndExternalCodesRequireDestinationReview() = runBlocking {
        val code = Scanned.Code("ABCDEFGHIJKL")
        val payload = LinkPayload(2, Workspace("Studio", "one", "mac"), Grant("id", "secret", 1),
            listOf(Route.Https("https://example.org")))
        for (external in listOf(true, false)) {
            val session = PairSession()
            val first = PairState.Review(code, external, paste = !external)
            val work = PairState.Working("Lookup")
            check(session.begin(first) && session.advance(first, work))
            check(session.lookup(work, first) { check(it == code.code); payload })
            val second = session.state.value as PairState.Review
            check(second.input == Scanned.Pair(payload) && second.external == external)
            check(!session.begin(PairState.Review(Scanned.Code("MNOPQRSTUVWX"), true)))
            check(session.advance(second, work))
            check(!session.lookup(work, second) { error("Already resolved") })
        }
        check(PairState.Review(code, false).lookupCode == null)
        check(PairState.Review(code.copy(origin = "https://host"), true).lookupCode == null)
    }

    @Test fun duplicateAfterJoinAndCancelledCandidates() = runBlocking {
        val session = PairSession()
        val old = SavedPlace(Place("old", "one", "Old", "server", "https", addedAt = 0), "old")
        val saved = old.copy(place = old.place.copy(id = "new"), token = "new")
        val review = PairState.Review(Scanned.Code("ABCDEFGHIJKL"), false, saved)
        val work = PairState.Working("Join")
        val discarded = mutableListOf<SavedPlace>()
        suspend fun finish(approved: List<SavedPlace>) =
            session.afterJoin(work, review, listOf(old), approved) { discarded += it }
        check(session.begin(work))
        launch { cancel(); check(!finish(emptyList())) }.join()
        check(discarded == listOf(saved))
        check(session.reset(work))
        check(!finish(emptyList()) && !finish(listOf(old)))
        check(discarded == listOf(saved, saved, saved) && session.state.value == PairState.Idle)
        check(session.begin(work))
        check(!finish(emptyList()) && session.state.value === review)
        check(session.advance(review, work))
        check(finish(listOf(old)) && session.state.value == PairState.Saving)
        check(discarded.size == 3)
    }

    @Test fun replacementRequiresCurrentApproval() {
        fun saved(id: String, env: String) = SavedPlace(
            Place(id, env, "Test", "server", "https", addedAt = 0), java.util.UUID.randomUUID().toString(),
        )
        val old = saved("old", "one")
        val other = saved("other", "two")
        val next = saved("new", "one")
        val vault = VaultContents("", listOf(old, other), other.place.id)
        check(runCatching { vault.withPairing(next, emptyList()) }.isFailure)
        check(runCatching { vault.withPairing(next, listOf(saved("old", "one"))) }.isFailure)
        check(runCatching { vault.withPairing(saved("other", "one"), listOf(old)) }.isFailure)
        check(vault.active == other.place.id && vault.places == listOf(old, other))
        val result = vault.withPairing(next, listOf(old))
        check(result.places == listOf(other, next) && result.active == next.place.id)
        check(next.token !in next.toString())
    }

    @Test fun pendingAndStaleAttempts() {
        val session = PairSession()
        val input = Scanned.Code(java.util.UUID.randomUUID().toString())
        val review = PairState.Review(input, true)
        check(session.begin(review))
        check(!session.begin(PairState.Review(input, true)))
        check(input.code !in review.toString())
        check(session.reset(review))
        val work = PairState.Working(input.code)
        check(input.code !in work.toString())
        check(session.begin(work))
        check(!session.reset(review))
        check(session.reset(work))
        val retry = PairState.Working(input.code)
        check(session.begin(retry))
        check(!session.advance(work, PairState.Saving))
        check(session.advance(retry, PairState.Saving))
        check(!session.reset(PairState.Saving))
        check(session.advance(PairState.Saving, PairState.StorageError))
        check(session.reset(PairState.StorageError))
    }
}
