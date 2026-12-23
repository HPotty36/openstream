package dev.openstream.watch

// A look takes a second or two and is a request YouTube counts; a video that keeps failing should not hammer it.
private const val LOOKS = 4
private const val LOOK_WINDOW_MS = 10 * 60_000L
private const val RENEWALS_PER_OPEN = 2

/**
 * Fresh addresses for the streams of one video. About one look in four at a YouTube video hands out addresses
 * that serve only the first minute or so and answer 403 past it; [fetch] looks at the video again, and its
 * addresses are mostly whole. One stream is matched to another by its itag, length and track.
 */
class StreamRenewal(private val fetch: () -> List<String>, private val now: () -> Long = System::currentTimeMillis) {
    private val latest = HashMap<String, String>()
    private val looks = ArrayDeque<Long>()

    /** The newest address known for the stream at [url]. */
    @Synchronized fun current(url: String): String = key(url)?.let { latest[it] } ?: url

    /** Another address for the stream at [url], which was turned away; null when there is none to try. */
    @Synchronized fun renew(url: String): String? {
        val key = key(url) ?: return null
        latest[key]?.let { if (it != url) return it }
        while (looks.isNotEmpty() && now() - looks.first() >= LOOK_WINDOW_MS) looks.removeFirst()
        if (looks.size >= LOOKS) return null
        looks.addLast(now())
        val found = try {
            fetch()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw e
        } catch (e: Exception) {
            return null
        }
        found.forEach { address -> key(address)?.let { latest[it] = address } }
        return latest[key]?.takeIf { it != url }
    }

    /**
     * [open] on the newest address of [url]; one [refused] is tried again on a fresh address, at most twice.
     * Gives back the address that opened along with what [open] returned.
     */
    fun <T> open(url: String, refused: (Exception) -> Boolean, open: (String) -> T): Pair<String, T> {
        var address = current(url)
        var renewals = 0
        while (true) {
            try {
                return address to open(address)
            } catch (e: Exception) {
                if (!refused(e) || renewals == RENEWALS_PER_OPEN) throw e
                address = renew(address) ?: throw e
                renewals++
            }
        }
    }

    private fun key(url: String): String? {
        val itag = ITAG.find(url)?.groupValues?.get(1) ?: return null
        val clen = CLEN.find(url)?.groupValues?.get(1) ?: return null
        val xtags = XTAGS.find(url)?.groupValues?.get(1).orEmpty()
        return "$itag/$clen/$xtags"
    }

    private companion object {
        val ITAG = Regex("[?&]itag=([^&]*)")
        val CLEN = Regex("[?&]clen=([^&]*)")
        val XTAGS = Regex("[?&]xtags=([^&]*)")
    }
}
