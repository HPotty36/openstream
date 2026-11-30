package dev.openstream.watch

import java.net.URI

/**
 * CHZZK signs a replay's master playlist with an `_lsu_sa_` query, and since late 2026 every quality
 * list and piece under it needs the same query. The links inside the playlists are relative and leave
 * it out, so a request on the same host without a query of its own gets the master's.
 */
internal fun carrySignature(master: String, request: String): String {
    val signed = runCatching { URI(master) }.getOrNull() ?: return request
    val query = signed.rawQuery?.takeIf { "_lsu_sa_=" in it } ?: return request
    val asked = runCatching { URI(request) }.getOrNull() ?: return request
    if (asked.rawQuery != null || !asked.host.equals(signed.host, ignoreCase = true)) return request
    return "$request?$query"
}
