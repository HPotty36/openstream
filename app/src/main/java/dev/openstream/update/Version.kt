package dev.openstream.update

private data class ParsedVersion(val numbers: List<Int>, val preRelease: String?)

/** "v1.2.3-beta" to ([1, 2, 3], "beta"); null when it is not a dotted number. */
private fun parseVersion(text: String): ParsedVersion? {
    val clean = text.trim().removePrefix("v").removePrefix("V").substringBefore('+')
    val core = clean.substringBefore('-')
    val pre = if ('-' in clean) clean.substringAfter('-').ifEmpty { null } else null
    if (core.isEmpty()) return null
    val numbers = core.split('.').map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
    return ParsedVersion(numbers, pre)
}

/** Whether a release tag names a later version than the installed one. False when either is not a version. */
fun isNewer(candidate: String, installed: String): Boolean {
    val a = parseVersion(candidate) ?: return false
    val b = parseVersion(installed) ?: return false
    for (i in 0 until maxOf(a.numbers.size, b.numbers.size)) {
        val x = a.numbers.getOrElse(i) { 0 }
        val y = b.numbers.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return when {
        a.preRelease == b.preRelease -> false
        a.preRelease == null -> true
        b.preRelease == null -> false
        else -> a.preRelease > b.preRelease
    }
}
