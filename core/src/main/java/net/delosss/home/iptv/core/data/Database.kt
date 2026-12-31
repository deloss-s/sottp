package net.delosss.home.iptv.core.data

import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "playlists")
internal class PlaylistRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** The link, sealed by [SecretBox]. */
    val link: ByteArray,
    /** The TV guide link from the playlist, sealed too. */
    val epgLink: ByteArray? = null,
    val channelCount: Int = 0,
    /** 0 asks for the playlist to be downloaded again. */
    val updatedAt: Long = 0,
)

@Entity(
    tableName = "channels",
    foreignKeys = [ForeignKey(PlaylistRow::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("playlistId", "number", unique = true)],
)
internal class ChannelRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val number: Int,
    val name: String,
    @ColumnInfo(name = "groupName") val group: String?,
    val logo: String?,
    val tvgId: String?,
    val tvgName: String?,
    val url: String,
    /** `Name: value` lines. */
    val headers: String,
    /** How far back the provider keeps the channel; 0 if it does not. */
    @ColumnInfo(defaultValue = "0") val archiveDays: Int = 0,
    val archiveType: String? = null,
    val archiveSource: String? = null,
)

/** The decoder that worked for a channel. Kept by name, because a refresh gives the channels new ids. */
@Entity(
    tableName = "decoders",
    primaryKeys = ["playlistId", "channelName"],
    foreignKeys = [ForeignKey(PlaylistRow::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)],
)
internal class DecoderRow(val playlistId: Long, val channelName: String, val decoder: String)

/** A saved playlist, without its link. */
data class Playlist(val id: Long, val name: String, val channelCount: Int, val updatedAt: Long)

/** What a list needs to show a channel. The address stays in the database until the channel is opened. */
data class Channel(
    val id: Long,
    val number: Int,
    val name: String,
    @ColumnInfo(name = "groupName") val group: String?,
    val logo: String?,
    val archiveDays: Int,
)

internal class StreamRow(
    val playlistId: Long,
    val name: String,
    val url: String,
    val headers: String,
    val decoder: String?,
    val archiveDays: Int,
    val archiveType: String?,
    val archiveSource: String?,
)

/** What a TV guide can know a channel by. */
internal class GuideChannel(val name: String, val tvgId: String?, val tvgName: String?, val archiveDays: Int)

@Dao
internal interface PlaylistDao {
    @Query("SELECT name, tvgId, tvgName, archiveDays FROM channels WHERE playlistId = :playlistId")
    suspend fun guideChannels(playlistId: Long): List<GuideChannel>

    @Query("SELECT id, name, channelCount, updatedAt FROM playlists ORDER BY id")
    fun playlists(): Flow<List<Playlist>>

    @Query("SELECT id, number, name, groupName, logo, archiveDays FROM channels WHERE playlistId = :playlistId ORDER BY number")
    fun channels(playlistId: Long): Flow<List<Channel>>

    @Query(
        "SELECT c.playlistId, c.name, c.url, c.headers, d.decoder, c.archiveDays, c.archiveType, c.archiveSource " +
            "FROM channels c " +
            "LEFT JOIN decoders d ON d.playlistId = c.playlistId AND d.channelName = c.name WHERE c.id = :channelId",
    )
    suspend fun stream(channelId: Long): StreamRow?

    @Upsert
    suspend fun remember(decoder: DecoderRow)

    @Query("DELETE FROM decoders")
    suspend fun forgetDecoders()

    @Query("SELECT * FROM playlists WHERE id = :id")
    suspend fun playlist(id: Long): PlaylistRow?

    @Insert
    suspend fun insert(playlist: PlaylistRow): Long

    @Insert
    suspend fun insert(channels: List<ChannelRow>)

    @Query("UPDATE playlists SET channelCount = :count, epgLink = :epgLink, updatedAt = :now WHERE id = :id")
    suspend fun setLoaded(id: Long, count: Int, epgLink: ByteArray?, now: Long)

    @Query("DELETE FROM channels WHERE playlistId = :playlistId")
    suspend fun deleteChannels(playlistId: Long)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)
}

@Database(
    entities = [PlaylistRow::class, ChannelRow::class, DecoderRow::class],
    version = 3,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3, spec = ReadAgain::class)],
)
internal abstract class AppDatabase : RoomDatabase() {
    abstract fun playlists(): PlaylistDao
}

/** The playlists were saved without what they say about the archive. */
internal class ReadAgain : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) = db.execSQL("UPDATE playlists SET updatedAt = 0")
}
