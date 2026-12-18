package dev.openstream.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

private fun stream(itag: Int, clen: Long, n: String) =
    "https://rr1---sn-3u-bh2zk.googlevideo.com/videoplayback?expire=1&itag=$itag&clen=$clen&c=VISIONOS&n=$n"

private class TurnedAway : Exception()

// Seen on the phone: about one look in four at a YouTube video came back with addresses that serve only the first
// minute or so and answer 403 past it, so playback stopped with ERROR_CODE_IO_BAD_HTTP_STATUS.
class StreamRenewalTest {
    private val video1 = stream(137, 2107853, "a")
    private val audio1 = stream(251, 3319868, "a")
    private val video2 = stream(137, 2107853, "b")
    private val audio2 = stream(251, 3319868, "b")
    private val video3 = stream(137, 2107853, "c")

    private var clock = 0L
    private val looks = mutableListOf<List<String>>()

    private fun renewal(vararg answers: List<String>): StreamRenewal {
        val queue = ArrayDeque(answers.toList())
        return StreamRenewal(fetch = { queue.removeFirst().also { looks += it } }, now = { clock })
    }

    @Test fun aStreamTurnedAwayGetsTheSameStreamFromAFreshLook() {
        val renewal = renewal(listOf(video2, audio2))
        assertEquals(video2, renewal.renew(video1))
        assertEquals(1, looks.size)
    }

    @Test fun theOtherStreamOfTheVideoTakesItsAddressFromTheSameLook() {
        val renewal = renewal(listOf(video2, audio2))
        renewal.renew(video1)
        assertEquals(audio2, renewal.current(audio1))
        assertEquals(audio2, renewal.renew(audio1))
        assertEquals(1, looks.size)
    }

    @Test fun anAddressNeverRenewedStaysAsItIs() {
        assertEquals(video1, renewal().current(video1))
    }

    @Test fun aFreshAddressTurnedAwayTooLooksAgain() {
        val renewal = renewal(listOf(video2), listOf(video3))
        assertEquals(video2, renewal.renew(video1))
        assertEquals(video3, renewal.renew(video2))
        assertEquals(2, looks.size)
    }

    @Test fun aStreamMissingFromTheFreshLookIsNotRenewed() {
        assertNull(renewal(listOf(stream(136, 999, "b"))).renew(video1))
    }

    @Test fun aLookThatFailsRenewsNothing() {
        val renewal = StreamRenewal(fetch = { throw IOException("offline") }, now = { clock })
        assertNull(renewal.renew(video1))
    }

    @Test fun onlyFourLooksAreTakenInTenMinutes() {
        val renewal = renewal(listOf(video2), listOf(video3), listOf(video2), listOf(video3), listOf(video2))
        assertEquals(video2, renewal.renew(video1))
        assertEquals(video3, renewal.renew(video2))
        assertEquals(video2, renewal.renew(video3))
        assertEquals(video3, renewal.renew(video2))
        assertNull(renewal.renew(video3))
        assertEquals(4, looks.size)
        clock += 10 * 60_000
        assertEquals(video2, renewal.renew(video3))
    }

    @Test fun openingTriesAFreshAddressWhenTheFirstIsTurnedAway() {
        val renewal = renewal(listOf(video2, audio2))
        val tried = mutableListOf<String>()
        val (used, result) = renewal.open(video1, refused = { it is TurnedAway }) { url ->
            tried += url
            if (url == video1) throw TurnedAway() else "opened"
        }
        assertEquals(video2, used)
        assertEquals("opened", result)
        assertEquals(listOf(video1, video2), tried)
    }

    @Test fun openingGivesUpAfterTwoFreshAddresses() {
        val renewal = renewal(listOf(video2), listOf(video3))
        val tried = mutableListOf<String>()
        assertThrows(TurnedAway::class.java) {
            renewal.open(video1, refused = { it is TurnedAway }) { url -> tried += url; throw TurnedAway() }
        }
        assertEquals(listOf(video1, video2, video3), tried)
    }

    @Test fun openingDoesNotRenewForOtherFailures() {
        val renewal = renewal(listOf(video2))
        assertThrows(IOException::class.java) {
            renewal.open(video1, refused = { it is TurnedAway }) { throw IOException("reset") }
        }
        assertEquals(0, looks.size)
    }
}
