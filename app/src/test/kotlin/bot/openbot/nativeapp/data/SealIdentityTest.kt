package bot.openbot.nativeapp.data

import bot.openbot.nativeapp.protocol.Place
import bot.openbot.nativeapp.protocol.SealTrustError
import org.junit.Assert.*
import org.junit.Test

class SealIdentityTest {
    @Test fun replaceRequiresSamePairAndSamePreviousPin() {
        val paired = SavedPlace(Place("one", "env", "name", "server", "https", addedAt = 0), "test", sealIdentity = "old")
        val vault = VaultContents("install", listOf(paired))
        val change = IdentityChange("old", "new")
        assertThrows(SealTrustError::class.java) { vault.replaceIdentity(paired.copy(token = "other"), change) }
        val updated = vault.replaceIdentity(paired, change)
        assertEquals("new", updated.places.single().sealIdentity)
        assertThrows(SealTrustError::class.java) { updated.replaceIdentity(paired, change) }
    }

    @Test fun identityIsBoundToOnePairingAndOnlyRePairingResetsIt() {
        fun place(id: String) = SavedPlace(Place(id, id, id, "server", "https", addedAt = 0), "test")
        val first = place("one")
        val other = place("two")
        val vault = VaultContents("install", listOf(first, other))
        val pinned = vault.pinIdentity(first, "issuer").pinIdentity(other, "different")
        assertEquals(pinned, pinned.pinIdentity(first, "issuer"))
        assertThrows(SealTrustError::class.java) { pinned.pinIdentity(first, "substitute") }
        val replacement = first.copy(token = "new")
        val paired = pinned.copy(places = listOf(replacement))
        assertThrows(SealTrustError::class.java) { paired.pinIdentity(first, "issuer") }
        assertEquals("new issuer", paired.pinIdentity(replacement, "new issuer").places.single().sealIdentity)
    }
}
