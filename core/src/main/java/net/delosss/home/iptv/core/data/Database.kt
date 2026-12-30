package net.delosss.home.iptv.core.data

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

internal class StreamRow(val url: String, val headers: String)

@Dao
internal interface PlaylistDao {
    @Query("SELECT id, name, channelCount, updatedAt FROM playlists ORDER BY id")
    fun playlists(): Flow<List<Playlist>>

    @Query("SELECT id, number, name, groupName, logo FROM channels WHERE playlistId = :playlistId ORDER BY number")
    fun channels(playlistId: Long): Flow<List<Channel>>

    @Query("SELECT url, headers FROM channels WHERE id = :channelId")
    suspend fun stream(channelId: Long): StreamRow?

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

@Database(entities = [PlaylistRow::class, ChannelRow::class], version = 1)
internal abstract class AppDatabase : RoomDatabase() {
    abstract fun playlists(): PlaylistDao
}
