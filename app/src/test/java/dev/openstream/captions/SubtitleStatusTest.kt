package dev.openstream.captions

import dev.openstream.subtitles.Stage
import dev.openstream.subtitles.SubtitleJob
import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleStatusTest {
    private fun job(stage: Stage, progress: Float = 0f) = SubtitleJob("content://v", "경기", stage, progress, createdAt = 0)

    @Test fun labelsEachStage() {
        assertEquals("자막 만들기", statusLabel(null))
        assertEquals("대기 중", statusLabel(job(Stage.QUEUED)))
        assertEquals("모델 받는 중 37%", statusLabel(job(Stage.PREPARING, 0.37f)))
        assertEquals("받아쓰는 중 10%", statusLabel(job(Stage.EXTRACTING, 0.5f)))
        assertEquals("받아쓰는 중 60%", statusLabel(job(Stage.TRANSCRIBING, 0.5f)))
        assertEquals("번역 중", statusLabel(job(Stage.TRANSLATING, 0.5f)))
        assertEquals("API 키를 저장하면 번역을 이어서 합니다.", statusLabel(job(Stage.WAITING_FOR_KEY)))
        assertEquals("자막 실패 · 다시 시도", statusLabel(job(Stage.FAILED)))
    }

    @Test fun readingTheScreenShowsHowFarItIs() {
        assertEquals("화면 글자 읽는 중 40%", statusLabel(job(Stage.READING_SCREEN, 0.4f)))
    }

    @Test fun doneSaysWhenTheScreenTextIsMissing() {
        assertEquals("자막 있음 · 화면 글자는 읽지 못함", statusLabel(job(Stage.DONE).copy(error = dev.openstream.subtitles.SCREEN_NOT_READ_MESSAGE)))
    }

    @Test fun doneCountsMissedSpans() {
        assertEquals("자막 있음 · 빠진 구간 2곳", statusLabel(job(Stage.DONE).copy(missed = 2)))
        assertEquals("자막 있음", statusLabel(job(Stage.DONE)))
    }
}
