package dev.openstream.subtitles

/** A word the speech engine and the translation should get right, such as a player's name, with its Korean spelling. */
data class GlossaryEntry(val ja: String, val ko: String, val note: String = "")
