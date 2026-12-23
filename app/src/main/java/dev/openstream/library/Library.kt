package dev.openstream.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.openstream.platform.Channel
import dev.openstream.platform.ItemKind
import dev.openstream.platform.PlatformId
import dev.openstream.platform.Playlist
import dev.openstream.platform.StreamItem
import dev.openstream.subtitles.GlossaryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** The three lists of videos the app keeps. */
enum class ItemList(val id: String) { FEED("feed"), HISTORY("history"), LATER("later") }

/**
 * Everything an account would otherwise hold, kept on the device: subscriptions, the feed built
 * from them, what was watched and how far, and the videos saved for later.
 */
class Library(context: Context, name: String? = "library.db") : SQLiteOpenHelper(context, name, null, 3) {
    private val _changes = MutableStateFlow(0)
    /** Goes up after every write; screens read their lists again when it does. */
    val changes: StateFlow<Int> = _changes

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE subscriptions(
                platform TEXT NOT NULL, channel_id TEXT NOT NULL, name TEXT NOT NULL, avatar TEXT,
                added_at INTEGER NOT NULL, PRIMARY KEY(platform, channel_id))""",
        )
        // sort_at: publication time in the feed, time watched in the history, time saved in the later list.
        db.execSQL(
            """CREATE TABLE items(
                list TEXT NOT NULL, platform TEXT NOT NULL, item_id TEXT NOT NULL, kind TEXT NOT NULL,
                title TEXT NOT NULL, channel_id TEXT NOT NULL, channel_name TEXT NOT NULL, channel_avatar TEXT,
                thumb TEXT, duration INTEGER, published_at INTEGER, published_text TEXT,
                position_ms INTEGER NOT NULL DEFAULT 0, sort_at INTEGER NOT NULL,
                PRIMARY KEY(list, platform, item_id))""",
        )
        db.execSQL("CREATE INDEX items_sort ON items(list, sort_at)")
        createPlaylists(db)
        createGlossary(db)
    }

    // Version 2 adds the playlists, version 3 the glossary, and nothing else; what an older version kept stays as it is.
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createPlaylists(db)
        if (oldVersion < 3) createGlossary(db)
    }

    /** How names and words the speech engine and the translation get wrong are to be written in subtitles. */
    private fun createGlossary(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE glossary(
                ja TEXT NOT NULL PRIMARY KEY, ko TEXT NOT NULL, note TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL)""",
        )
    }

    suspend fun glossary(): List<GlossaryEntry> = read { db ->
        db.rawQuery("SELECT ja, ko, note FROM glossary ORDER BY ja", null).use { c ->
            buildList { while (c.moveToNext()) add(GlossaryEntry(c.getString(0), c.getString(1), c.getString(2))) }
        }
    }

    suspend fun putGlossary(entry: GlossaryEntry) = write { db ->
        val values = ContentValues().apply {
            put("ja", entry.ja)
            put("ko", entry.ko)
            put("note", entry.note)
            put("updated_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("glossary", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Atomically replaces [oldJa] with [entry] inside a single transaction. */
    suspend fun replaceGlossary(oldJa: String?, entry: GlossaryEntry) = write { db ->
        if (oldJa != null && oldJa != entry.ja) db.delete("glossary", "ja=?", arrayOf(oldJa))
        val values = ContentValues().apply {
            put("ja", entry.ja)
            put("ko", entry.ko)
            put("note", entry.note)
            put("updated_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("glossary", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    suspend fun removeGlossary(ja: String) = write { db -> db.delete("glossary", "ja=?", arrayOf(ja)) }

    /**
     * A row for every playlist played or saved: [saved] marks the ones in the library; item_id, item_index
     * and finished are how far it was watched (see [PlaylistProgress]).
     */
    private fun createPlaylists(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE playlists(
                platform TEXT NOT NULL, playlist_id TEXT NOT NULL, title TEXT NOT NULL,
                channel_id TEXT NOT NULL, channel_name TEXT NOT NULL, channel_avatar TEXT, thumb TEXT, video_count INTEGER,
                saved INTEGER NOT NULL DEFAULT 0, saved_at INTEGER,
                item_id TEXT, item_index INTEGER, finished INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL, PRIMARY KEY(platform, playlist_id))""",
        )
    }

    private suspend fun <T> read(block: (SQLiteDatabase) -> T): T = withContext(Dispatchers.IO) { block(readableDatabase) }

    private suspend fun <T> write(block: (SQLiteDatabase) -> T): T = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            block(db).also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }.also { _changes.update { it + 1 } }

    suspend fun subscriptions(): List<Channel> = read { db ->
        db.rawQuery("SELECT platform, channel_id, name, avatar FROM subscriptions ORDER BY name COLLATE NOCASE", null).use { c ->
            buildList { while (c.moveToNext()) add(Channel(platform(c.getString(0)), c.getString(1), c.getString(2), c.getString(3))) }
        }
    }

    suspend fun isSubscribed(channel: Channel): Boolean = read { db ->
        db.rawQuery("SELECT 1 FROM subscriptions WHERE platform=? AND channel_id=?", arrayOf(channel.platform.id, channel.id))
            .use { it.moveToFirst() }
    }

    /** Returns how many of [channels] were new. */
    suspend fun subscribe(channels: List<Channel>): Int = write { db ->
        val now = System.currentTimeMillis()
        channels.count { channel ->
            val values = ContentValues().apply {
                put("platform", channel.platform.id)
                put("channel_id", channel.id)
                put("name", channel.name)
                put("avatar", channel.avatarUrl)
                put("added_at", now)
            }
            db.insertWithOnConflict("subscriptions", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
        }
    }

    /** For channels that came from an import file, which carries names but no pictures. */
    suspend fun setAvatar(channel: Channel, avatarUrl: String) = write { db ->
        db.update(
            "subscriptions", ContentValues().apply { put("avatar", avatarUrl) },
            "platform=? AND channel_id=?", arrayOf(channel.platform.id, channel.id),
        )
    }

    suspend fun unsubscribe(channel: Channel) = write { db ->
        val key = arrayOf(channel.platform.id, channel.id)
        db.delete("subscriptions", "platform=? AND channel_id=?", key)
        db.delete("items", "list='feed' AND platform=? AND channel_id=?", key)
    }

    private fun putItems(db: SQLiteDatabase, list: ItemList, items: List<StreamItem>, positionMs: Long, preservePosition: Boolean) {
        val now = System.currentTimeMillis()
        items.forEachIndexed { index, item ->
            val effectivePos = if (preservePosition) {
                db.rawQuery(
                    "SELECT position_ms FROM items WHERE list=? AND platform=? AND item_id=?",
                    arrayOf(list.id, item.platform.id, item.id),
                ).use { if (it.moveToFirst()) it.getLong(0) else positionMs }
            } else {
                positionMs
            }
            val values = ContentValues().apply {
                put("list", list.id)
                put("platform", item.platform.id)
                put("item_id", item.id)
                put("kind", item.kind.name)
                put("title", item.title)
                put("channel_id", item.channel.id)
                put("channel_name", item.channel.name)
                put("channel_avatar", item.channel.avatarUrl)
                put("thumb", item.thumbnailUrl)
                put("duration", item.durationSeconds)
                put("published_at", item.publishedAt)
                put("published_text", item.publishedText)
                put("position_ms", effectivePos)
                put("sort_at", if (list == ItemList.FEED) item.publishedAt ?: now else now + index)
            }
            db.insertWithOnConflict("items", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    /** Adds or replaces [items] in [list]. In the feed an item keeps the place its publication time gives it. */
    suspend fun put(list: ItemList, items: List<StreamItem>, positionMs: Long = 0, preservePosition: Boolean = false) = write { db ->
        putItems(db, list, items, positionMs, preservePosition)
    }

    suspend fun remove(list: ItemList, item: StreamItem) = write { db ->
        db.delete("items", "list=? AND platform=? AND item_id=?", arrayOf(list.id, item.platform.id, item.id))
    }

    /** "platform|id" of everything in the feed, to tell afterwards what a refresh added. */
    suspend fun feedKeys(): Set<String> = read { db ->
        db.rawQuery("SELECT platform, item_id FROM items WHERE list='feed'", null).use { c ->
            buildSet { while (c.moveToNext()) add("${c.getString(0)}|${c.getString(1)}") }
        }
    }

    /** Replaces what the feed knows about live broadcasts atomically in one transaction. */
    suspend fun refreshFeed(items: List<StreamItem>) = write { db ->
        db.delete("items", "list='feed' AND kind='LIVE'", null)
        putItems(db, ItemList.FEED, items, positionMs = 0, preservePosition = false)
    }

    suspend fun clear(list: ItemList) = write { db -> db.delete("items", "list=?", arrayOf(list.id)) }

    suspend fun contains(list: ItemList, item: StreamItem): Boolean = read { db ->
        db.rawQuery("SELECT 1 FROM items WHERE list=? AND platform=? AND item_id=?", arrayOf(list.id, item.platform.id, item.id))
            .use { it.moveToFirst() }
    }

    /** Where the video was left, in milliseconds; 0 when it was never watched. */
    suspend fun position(item: StreamItem): Long = read { db ->
        db.rawQuery("SELECT position_ms FROM items WHERE list='history' AND platform=? AND item_id=?", arrayOf(item.platform.id, item.id))
            .use { if (it.moveToFirst()) it.getLong(0) else 0L }
    }

    /** Where each of [items] was left, by item id; ones never watched are missing. */
    suspend fun positions(items: List<StreamItem>): Map<String, Long> = read { db ->
        if (items.isEmpty()) return@read emptyMap()
        buildMap {
            items.groupBy { it.platform }.forEach { (platform, group) ->
                group.map { it.id }.distinct().chunked(200).forEach { ids ->
                    val placeholders = ids.joinToString(",") { "?" }
                    val args = arrayOf(platform.id) + ids.toTypedArray()
                    db.rawQuery("SELECT item_id, position_ms FROM items WHERE list='history' AND platform=? AND item_id IN ($placeholders)", args).use { c ->
                        while (c.moveToNext()) put(c.getString(0), c.getLong(1))
                    }
                }
            }
        }
    }

    private val Playlist.key get() = arrayOf(platform.id, id)

    // SQLite on Android 8 has no upsert, so a row is made when missing and then brought up to date.
    private fun keepPlaylist(db: SQLiteDatabase, playlist: Playlist, extra: ContentValues.() -> Unit = {}) {
        val values = ContentValues().apply {
            put("title", playlist.title)
            put("channel_id", playlist.channel.id)
            put("channel_name", playlist.channel.name)
            put("channel_avatar", playlist.channel.avatarUrl)
            put("thumb", playlist.thumbnailUrl)
            put("video_count", playlist.videoCount)
            put("updated_at", System.currentTimeMillis())
            extra()
        }
        val row = ContentValues(values).apply {
            put("platform", playlist.platform.id)
            put("playlist_id", playlist.id)
        }
        db.insertWithOnConflict("playlists", null, row, SQLiteDatabase.CONFLICT_IGNORE)
        db.update("playlists", values, "platform=? AND playlist_id=?", playlist.key)
    }

    suspend fun savePlaylist(playlist: Playlist, saved: Boolean) = write { db ->
        keepPlaylist(db, playlist) {
            put("saved", if (saved) 1 else 0)
            if (saved) put("saved_at", System.currentTimeMillis())
        }
    }

    suspend fun isPlaylistSaved(playlist: Playlist): Boolean = read { db ->
        db.rawQuery("SELECT 1 FROM playlists WHERE platform=? AND playlist_id=? AND saved=1", playlist.key).use { it.moveToFirst() }
    }

    /** The saved playlists, the most recently saved first. */
    suspend fun savedPlaylists(): List<SavedPlaylist> = read { db ->
        db.rawQuery("SELECT * FROM playlists WHERE saved=1 ORDER BY saved_at DESC", null).use { c ->
            buildList { while (c.moveToNext()) add(SavedPlaylist(playlist(c), progress(c))) }
        }
    }

    suspend fun playlistProgress(playlist: Playlist): PlaylistProgress? = read { db ->
        db.rawQuery("SELECT * FROM playlists WHERE platform=? AND playlist_id=?", playlist.key).use { if (it.moveToFirst()) progress(it) else null }
    }

    suspend fun setPlaylistProgress(playlist: Playlist, progress: PlaylistProgress) = write { db ->
        keepPlaylist(db, playlist) {
            put("item_id", progress.itemId)
            put("item_index", progress.index)
            put("finished", if (progress.finished) 1 else 0)
        }
    }

    /** Brings a known playlist's title, picture and count up to date; one never played or saved is left out. */
    suspend fun updatePlaylist(playlist: Playlist) = write { db ->
        val known = db.rawQuery("SELECT 1 FROM playlists WHERE platform=? AND playlist_id=?", playlist.key).use { it.moveToFirst() }
        if (known) keepPlaylist(db, playlist)
    }

    private fun playlist(c: Cursor): Playlist {
        fun text(name: String): String? = c.getColumnIndexOrThrow(name).let { if (c.isNull(it)) null else c.getString(it) }
        val platform = platform(text("platform")!!)
        return Playlist(
            platform = platform,
            id = text("playlist_id")!!,
            title = text("title")!!,
            channel = Channel(platform, text("channel_id")!!, text("channel_name")!!, text("channel_avatar")),
            thumbnailUrl = text("thumb"),
            videoCount = c.getColumnIndexOrThrow("video_count").let { if (c.isNull(it)) null else c.getInt(it) },
        )
    }

    private fun progress(c: Cursor): PlaylistProgress? {
        val item = c.getColumnIndexOrThrow("item_id").let { if (c.isNull(it)) null else c.getString(it) } ?: return null
        return PlaylistProgress(item, c.getInt(c.getColumnIndexOrThrow("item_index")), c.getInt(c.getColumnIndexOrThrow("finished")) == 1)
    }

    /** Newest first. [shorts]: null for everything, otherwise only shorts or only the rest. */
    suspend fun items(list: ItemList, shorts: Boolean? = null, limit: Int? = 400): List<StreamItem> = read { db ->
        val kind = when (shorts) {
            null -> ""
            true -> " AND kind='SHORT'"
            false -> " AND kind<>'SHORT'"
        }
        val cap = if (limit != null) " LIMIT $limit" else ""
        db.rawQuery("SELECT * FROM items WHERE list=?$kind ORDER BY sort_at DESC$cap", arrayOf(list.id)).use { c ->
            buildList { while (c.moveToNext()) add(item(c)) }
        }
    }

    /** All live broadcasts currently in the feed, regardless of the regular feed row cap. */
    suspend fun liveFeedItems(): List<StreamItem> = read { db ->
        db.rawQuery("SELECT * FROM items WHERE list='feed' AND kind='LIVE' ORDER BY sort_at DESC", null).use { c ->
            buildList { while (c.moveToNext()) add(item(c)) }
        }
    }

    private fun item(c: Cursor): StreamItem {
        fun text(name: String): String? = c.getColumnIndexOrThrow(name).let { if (c.isNull(it)) null else c.getString(it) }
        fun number(name: String): Long? = c.getColumnIndexOrThrow(name).let { if (c.isNull(it)) null else c.getLong(it) }
        val platform = platform(text("platform")!!)
        return StreamItem(
            platform = platform,
            id = text("item_id")!!,
            kind = runCatching { ItemKind.valueOf(text("kind")!!) }.getOrDefault(ItemKind.VIDEO),
            title = text("title")!!,
            channel = Channel(platform, text("channel_id")!!, text("channel_name")!!, text("channel_avatar")),
            thumbnailUrl = text("thumb"),
            durationSeconds = number("duration"),
            publishedAt = number("published_at"),
            publishedText = text("published_text"),
        )
    }

    private fun platform(id: String): PlatformId = PlatformId.entries.firstOrNull { it.id == id } ?: PlatformId.YOUTUBE
}
