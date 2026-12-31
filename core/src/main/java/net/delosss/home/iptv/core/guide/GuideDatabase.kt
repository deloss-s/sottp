package net.delosss.home.iptv.core.guide

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase

/** Which guide channel belongs to a playlist channel. By name, because a refresh gives the channels new ids. */
@Entity(tableName = "links", primaryKeys = ["playlistId", "channelName"])
internal class LinkRow(val playlistId: Long, val channelName: String, val guideId: String)

@Entity(tableName = "programmes", indices = [Index("playlistId", "guideId", "start")])
internal class ProgrammeRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val guideId: String,
    val start: Long,
    val stop: Long,
    val title: String,
    val description: String?,
)

/** What was loaded and when. [source] is a hash of the links, which may hold a personal key. */
@Entity(tableName = "loads")
internal class LoadRow(@PrimaryKey val playlistId: Long, val source: Int, val loadedAt: Long)

/** Times are in milliseconds since 1970. */
data class Programme(val title: String, val description: String?, val start: Long, val stop: Long)

internal class ChannelProgramme(
    val channelName: String,
    val title: String,
    val description: String?,
    val start: Long,
    val stop: Long,
)

@Dao
internal interface GuideDao {
    @Query(
        "SELECT l.channelName, p.title, p.description, p.start, p.stop FROM links l " +
            "JOIN programmes p ON p.playlistId = l.playlistId AND p.guideId = l.guideId " +
            "WHERE l.playlistId = :playlistId AND p.start BETWEEN :now - 86400000 AND :now AND p.stop > :now ORDER BY p.start",
    )
    suspend fun now(playlistId: Long, now: Long): List<ChannelProgramme>

    @Query(
        "SELECT p.title, p.description, p.start, p.stop FROM links l " +
            "JOIN programmes p ON p.playlistId = l.playlistId AND p.guideId = l.guideId " +
            "WHERE l.playlistId = :playlistId AND l.channelName = :channelName AND p.stop > :from " +
            "ORDER BY p.start LIMIT :limit",
    )
    suspend fun since(playlistId: Long, channelName: String, from: Long, limit: Int): List<Programme>

    @Query("SELECT COUNT(*) FROM links WHERE playlistId = :playlistId")
    suspend fun linkCount(playlistId: Long): Int

    @Query("SELECT * FROM loads WHERE playlistId = :playlistId")
    suspend fun load(playlistId: Long): LoadRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(load: LoadRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLinks(links: List<LinkRow>)

    @Insert
    suspend fun insertProgrammes(programmes: List<ProgrammeRow>)

    @Query("DELETE FROM links WHERE playlistId = :playlistId")
    suspend fun deleteLinks(playlistId: Long)

    @Query("DELETE FROM programmes WHERE playlistId = :playlistId")
    suspend fun deleteProgrammes(playlistId: Long)

    @Query("DELETE FROM loads WHERE playlistId = :playlistId")
    suspend fun deleteLoad(playlistId: Long)
}

/** Apart from the playlists: everything here can be downloaded again. */
@Database(entities = [LinkRow::class, ProgrammeRow::class, LoadRow::class], version = 1)
internal abstract class GuideDatabase : RoomDatabase() {
    abstract fun guide(): GuideDao
}
