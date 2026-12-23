package dev.openstream.watch

import org.junit.Assert.assertEquals
import org.junit.Test

class SignedHlsTest {
    private val master = "https://b01-kr-naver-vod.pstatic.net/glive/c/read/v2/VOD_ALPHA/glive_2026_11_30_3534/hls/1174bebe.m3u8?_lsu_sa_=6a15a5&e=1&s=2"
    private val dir = "https://b01-kr-naver-vod.pstatic.net/glive/c/read/v2/VOD_ALPHA/glive_2026_11_30_3534/hls"

    // As CHZZK's replays now answer: the quality lists and pieces 400 without the master's signature.
    @Test fun carriesTheSignatureToListsAndPieces() {
        assertEquals("$dir/edfa61eb.m3u8?_lsu_sa_=6a15a5&e=1&s=2", carrySignature(master, "$dir/edfa61eb.m3u8"))
        assertEquals("$dir/edfa61eb-0.ts?_lsu_sa_=6a15a5&e=1&s=2", carrySignature(master, "$dir/edfa61eb-0.ts"))
    }

    @Test fun leavesOtherAddressesAlone() {
        assertEquals("$dir/a.m3u8?own=1", carrySignature(master, "$dir/a.m3u8?own=1"))
        assertEquals("https://other.example/a.ts", carrySignature(master, "https://other.example/a.ts"))
        val unsigned = "https://usher.ttvnw.net/vod/1.m3u8?sig=a&token=b"
        assertEquals("https://video-edge.ttvnw.net/a.ts", carrySignature(unsigned, "https://video-edge.ttvnw.net/a.ts"))
        assertEquals("https://usher.ttvnw.net/vod/x.m3u8", carrySignature(unsigned, "https://usher.ttvnw.net/vod/x.m3u8"))
    }

    @Test fun rejectsHttpAndPortMismatchAndPreservesFragment() {
        val httpRequest = "http://b01-kr-naver-vod.pstatic.net/glive/c/read/v2/VOD_ALPHA/glive_2026_11_30_3534/hls/a.ts"
        assertEquals(httpRequest, carrySignature(master, httpRequest))
        val otherPort = "https://b01-kr-naver-vod.pstatic.net:8443/glive/c/read/v2/VOD_ALPHA/glive_2026_11_30_3534/hls/a.ts"
        assertEquals(otherPort, carrySignature(master, otherPort))
        val httpMaster = master.replaceFirst("https://", "http://")
        assertEquals("$dir/a.ts", carrySignature(httpMaster, "$dir/a.ts"))
        assertEquals("$dir/a.ts?_lsu_sa_=6a15a5&e=1&s=2#frag", carrySignature(master, "$dir/a.ts#frag"))
    }
}
