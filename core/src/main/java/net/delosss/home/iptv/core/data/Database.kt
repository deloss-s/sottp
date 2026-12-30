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
)

internal class StreamRow(
    val playlistId: Long,
    val name: String,
    val url: String,
    val headers: String,
    val decoder: String?,
)

/** What a TV guide can know a channel by. */
internal class GuideChannel(val name: String, val tvgId: String?, val tvgName: String?)

@Dao
internal interface PlaylistDao {
    @Query("SELECT name, tvgId, tvgName FROM channels WHERE playlistId = :playlistId")
    suspend fun guideChannels(playlistId: Long): List<GuideChannel>

    @Query("SELECT id, name, channelCount, updatedAt FROM playlists ORDER BY id")
    fun playlists(): Flow<List<Playlist>>

    @Query("SELECT id, number, name, groupName, logo FROM channels WHERE playlistId = :playlistId ORDER BY number")
    fun channels(playlistId: Long): Flow<List<Channel>>

    @Query(
        "SELECT c.playlistId, c.name, c.url, c.headers, d.decoder FROM channels c " +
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
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
internal abstract class AppDatabase : RoomDatabase() {
    abstract fun playlists(): PlaylistDao
}
