package dev.openstream.settings

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Comments and chat are a lot of short text and little thinking, so the fast model translates them. */
const val TRANSLATION_MODEL = "claude-haiku-5-5"

/**
 * Subtitles also fix misheard words, and the fast model left them as heard: セーブ written 西武 became the team
 * 세이부, ジャイアンツ became 라이온즈. This one read them right, at twenty times the price: about 100 won for a
 * 13-minute video.
 */
const val SUBTITLE_MODEL = "claude-sonnet-5-5"

/**
 * Reads the text shown in a video's pictures and translates it. Printed text has no misheard words to put right,
 * and a picture every few seconds adds up: the fast model keeps a 13-minute video at tens of won, where the one
 * used for speech would cost several times the speech itself.
 */
const val SCREEN_MODEL = "claude-haiku-5-5"

enum class ThemeMode(val id: String) { SYSTEM("system"), LIGHT("light"), DARK("dark") }

/** What a playing video does when the app is left: shrink into a small window, go on as sound only, or stop. */
enum class LeaveMode(val id: String) { PIP("pip"), AUDIO("audio"), PAUSE("pause") }

fun themeModeById(id: String?): ThemeMode = ThemeMode.entries.firstOrNull { it.id == id } ?: ThemeMode.SYSTEM

/** The theme, the Anthropic API key (stored encrypted) and the content switches. */
class AppSettings(context: Context, private val secrets: SecretStore, prefsName: String = "settings") {
    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    private val _themeMode = MutableStateFlow(themeModeById(prefs.getString("theme", null)))
    val themeMode: StateFlow<ThemeMode> = _themeMode

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString("theme", mode.id).apply()
        _themeMode.value = mode
    }

    private val _showAgeRestricted = MutableStateFlow(prefs.getBoolean("show_age_restricted", true))
    val showAgeRestricted: StateFlow<Boolean> = _showAgeRestricted

    fun setShowAgeRestricted(on: Boolean) {
        prefs.edit().putBoolean("show_age_restricted", on).apply()
        _showAgeRestricted.value = on
    }

    private val _sponsorBlock = MutableStateFlow(prefs.getBoolean("sponsor_block", true))
    val sponsorBlock: StateFlow<Boolean> = _sponsorBlock

    fun setSponsorBlock(on: Boolean) {
        prefs.edit().putBoolean("sponsor_block", on).apply()
        _sponsorBlock.value = on
    }

    private val _leaveMode = MutableStateFlow(LeaveMode.entries.firstOrNull { it.id == prefs.getString("leave_mode", null) } ?: LeaveMode.PIP)
    val leaveMode: StateFlow<LeaveMode> = _leaveMode

    fun setLeaveMode(mode: LeaveMode) {
        prefs.edit().putString("leave_mode", mode.id).apply()
        _leaveMode.value = mode
    }

    // Playing a playlist goes on to its next video by itself unless this is turned off.
    private val _autoplay = MutableStateFlow(prefs.getBoolean("autoplay", true))
    val autoplay: StateFlow<Boolean> = _autoplay

    fun setAutoplay(on: Boolean) {
        prefs.edit().putBoolean("autoplay", on).apply()
        _autoplay.value = on
    }

    private val _notifyUpdates = MutableStateFlow(prefs.getBoolean("notify_updates", false))
    val notifyUpdates: StateFlow<Boolean> = _notifyUpdates

    fun setNotifyUpdates(on: Boolean) {
        prefs.edit().putBoolean("notify_updates", on).apply()
        _notifyUpdates.value = on
    }

    // Transcribing a long video keeps the phone busy for a while, so it can wait for the charger.
    private val _subtitlesChargingOnly = MutableStateFlow(prefs.getBoolean("subtitles_charging_only", false))
    val subtitlesChargingOnly: StateFlow<Boolean> = _subtitlesChargingOnly

    fun setSubtitlesChargingOnly(on: Boolean) {
        prefs.edit().putBoolean("subtitles_charging_only", on).apply()
        _subtitlesChargingOnly.value = on
    }

    // Captions and telops in the picture get subtitles too; reading them costs more than translating the speech.
    private val _subtitlesScreenText = MutableStateFlow(prefs.getBoolean("subtitles_screen_text", true))
    val subtitlesScreenText: StateFlow<Boolean> = _subtitlesScreenText

    fun setSubtitlesScreenText(on: Boolean) {
        prefs.edit().putBoolean("subtitles_screen_text", on).apply()
        _subtitlesScreenText.value = on
    }

    @Volatile
    private var apiKey: String? = prefs.getString("api_key_enc", null)?.let { runCatching { secrets.decrypt(it) }.getOrNull() }
    private val _apiKeyHint = MutableStateFlow(hint())

    /** Last four characters of the saved key, or null when none is saved. */
    val apiKeyHint: StateFlow<String?> = _apiKeyHint

    private fun hint() = apiKey?.takeLast(4)

    fun setApiKey(key: String?): Boolean {
        val clean = key?.trim()?.takeIf { it.isNotEmpty() }
        val encrypted = if (clean == null) null else runCatching { secrets.encrypt(clean) }.getOrNull() ?: return false
        prefs.edit().apply {
            if (encrypted == null) remove("api_key_enc") else putString("api_key_enc", encrypted)
        }.apply()
        apiKey = clean
        _apiKeyHint.value = hint()
        return true
    }

    fun apiKeyBlocking(): String? = apiKey

    /** When the app last asked GitHub for a newer release, in epoch milliseconds; 0 when it never did. */
    var lastUpdateCheck: Long
        get() = prefs.getLong("last_update_check", 0L)
        set(value) = prefs.edit().putLong("last_update_check", value).apply()

    /** When the subscription feed was last refreshed, in epoch milliseconds; 0 when it never was. */
    var lastFeedRefresh: Long
        get() = prefs.getLong("last_feed_refresh", 0L)
        set(value) = prefs.edit().putLong("last_feed_refresh", value).apply()
}
