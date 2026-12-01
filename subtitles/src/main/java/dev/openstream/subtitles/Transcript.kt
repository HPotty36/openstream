package dev.openstream.subtitles

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Where the speech probably was but came out as almost nothing. */
data class MissedSpan(val startMs: Long, val endMs: Long)

/** What has been transcribed so far; [doneSamples] is where to go on from. */
data class Transcript(
    val doneSamples: Long = 0,
    val complete: Boolean = false,
    val lines: List<JaLine> = emptyList(),
    val missed: List<MissedSpan> = emptyList(),
)

fun Transcript.toJson(): String = buildJsonObject {
    put("version", 1)
    put("doneSamples", doneSamples)
    put("complete", complete)
    putJsonArray("lines") { lines.forEach { addJsonObject { put("s", it.startMs); put("e", it.endMs); put("t", it.text) } } }
    putJsonArray("missed") { missed.forEach { addJsonObject { put("s", it.startMs); put("e", it.endMs) } } }
}.toString()

fun transcriptOf(json: String): Transcript {
    val root = Json.parseToJsonElement(json).jsonObject
    fun JsonObject.long(key: String) = getValue(key).jsonPrimitive.long
    return Transcript(
        doneSamples = root.long("doneSamples"),
        complete = root.getValue("complete").jsonPrimitive.boolean,
        lines = root.getValue("lines").jsonArray.map { it.jsonObject.let { o -> JaLine(o.long("s"), o.long("e"), o.getValue("t").jsonPrimitive.content) } },
        missed = root.getValue("missed").jsonArray.map { it.jsonObject.let { o -> MissedSpan(o.long("s"), o.long("e")) } },
    )
}
