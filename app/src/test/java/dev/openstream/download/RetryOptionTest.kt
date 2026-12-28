package dev.openstream.download

import dev.openstream.platform.DownloadOption
import org.junit.Assert.assertEquals
import org.junit.Test

class RetryOptionTest {
    private val old = DownloadOption("720p", videoUrl = "https://old/v", audioUrl = "https://old/a")

    // The addresses a platform hands out stop working after some hours, so a retry asks for new ones.
    @Test fun aRetryTakesTheSameQualityAtItsNewAddress() {
        val fresh = listOf(
            DownloadOption("1080p", "https://new/v1080", "https://new/a"),
            DownloadOption("720p", "https://new/v720", "https://new/a"),
        )
        assertEquals(fresh[1], optionForRetry(old, fresh))
    }

    @Test fun aQualityThatIsGoneFallsBackToWhatWasAskedFor() {
        assertEquals(old, optionForRetry(old, listOf(DownloadOption("480p", "https://new/v480", "https://new/a"))))
        assertEquals(old, optionForRetry(old, emptyList()))
    }
}
