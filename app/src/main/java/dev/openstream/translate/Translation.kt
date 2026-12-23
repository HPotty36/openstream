package dev.openstream.translate

/** Where a text the reader asked to translate stands. */
sealed interface Translation {
    data object Loading : Translation
    data class Done(val text: String) : Translation
    data class Failed(val message: String) : Translation
}

/** What a text shows once its translation is back; one handed back unchanged was not translated and can be asked for again. */
fun translationOf(from: String, to: String): Translation =
    if (to.isBlank() || to.trim() == from.trim()) Translation.Failed("번역하지 못했습니다.") else Translation.Done(to)
