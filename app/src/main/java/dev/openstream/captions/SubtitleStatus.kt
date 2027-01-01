package dev.openstream.captions

import dev.openstream.subtitles.Stage
import dev.openstream.subtitles.SubtitleJob
import kotlin.math.roundToInt

/** What a video's subtitles button says. Taking the audio out counts as the first fifth of transcribing. */
fun statusLabel(job: SubtitleJob?): String {
    if (job == null) return "자막 만들기"
    val p = (job.progress * 100).roundToInt().coerceIn(0, 100)
    return when (job.stage) {
        Stage.QUEUED -> "대기 중"
        Stage.PREPARING -> "모델 받는 중 $p%"
        Stage.EXTRACTING -> "받아쓰는 중 ${p / 5}%"
        Stage.TRANSCRIBING -> "받아쓰는 중 ${20 + p * 4 / 5}%"
        Stage.READING_SCREEN -> "화면 글자 읽는 중 $p%"
        Stage.TRANSLATING -> "번역 중"
        Stage.WAITING_FOR_KEY -> "API 키를 저장하면 번역을 이어서 합니다."
        Stage.DONE -> if (job.error == dev.openstream.subtitles.SCREEN_NOT_READ_MESSAGE) "자막 있음 · 화면 글자는 읽지 못함" else if (job.missed > 0) "자막 있음 · 빠진 구간 ${job.missed}곳" else "자막 있음"
        Stage.FAILED -> "자막 실패 · 다시 시도"
    }
}
