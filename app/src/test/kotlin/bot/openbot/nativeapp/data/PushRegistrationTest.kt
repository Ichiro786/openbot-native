package bot.openbot.nativeapp.data

import bot.openbot.nativeapp.protocol.Place
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class PushRegistrationTest {
    @Test fun refreshReachesEveryInactivePlaceEvenAfterAConnectionFailure() = runTest {
        val places = listOf("a", "b", "c").map { id ->
            SavedPlace(Place(id, id, id, "server", "https", addedAt = 0), "test")
        }
        val sent = mutableListOf<String>()
        for (token in listOf("first", "new")) {
            registerInactive(places, "b") {
                sent.add(it.place.id + token)
                if (it.place.id == "a") throw java.io.IOException()
            }
        }
        assertEquals(listOf("afirst", "cfirst", "anew", "cnew"), sent)
    }
}
