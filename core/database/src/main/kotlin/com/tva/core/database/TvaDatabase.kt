package com.tva.core.database

import android.content.Context
import android.content.SharedPreferences
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.tva.core.database.dao.LivePlaylistDao
import com.tva.core.database.dao.QuickJsSpiderDao
import com.tva.core.database.dao.SiteHealthDao
import com.tva.core.database.dao.SubtitleCacheDao
import com.tva.core.database.dao.TimelineSnapshotDao
import com.tva.core.database.dao.WatchHistoryDao
import com.tva.core.database.entity.LivePlaylistEntity
import com.tva.core.database.entity.QuickJsSpiderEntity
import com.tva.core.database.entity.SiteHealthEntity
import com.tva.core.database.entity.SubtitleCacheEntity
import com.tva.core.database.entity.TimelineSnapshotEntity
import com.tva.core.database.entity.WatchHistoryEntity
import com.tva.core.model.LlmConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Database(
    entities = [
        TimelineSnapshotEntity::class,
        SiteHealthEntity::class,
        WatchHistoryEntity::class,
        SubtitleCacheEntity::class,
        QuickJsSpiderEntity::class,
        LivePlaylistEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class TvaDatabase : RoomDatabase() {
    abstract fun timelineSnapshotDao(): TimelineSnapshotDao
    abstract fun siteHealthDao(): SiteHealthDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun subtitleCacheDao(): SubtitleCacheDao
    abstract fun quickJsSpiderDao(): QuickJsSpiderDao
    abstract fun livePlaylistDao(): LivePlaylistDao
}

@Singleton
class LlmConfigStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val prefs: SharedPreferences by lazy {
        runCatching {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "tva_secure_llm_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.getOrElse {
            // Fallback for low-end TV boxes without hardware keystore support
            context.getSharedPreferences("tva_llm_prefs_fallback", Context.MODE_PRIVATE)
        }
    }

    private val _config = MutableStateFlow(readStored())
    val configFlow: Flow<LlmConfig> = _config.asStateFlow()

    fun current(): LlmConfig = _config.value

    fun save(config: LlmConfig) {
        val normalized = config.copy(
            baseUrl = config.baseUrl.trim().trimEnd('/'),
            apiKey = config.apiKey.trim(),
            fastModel = config.fastModel.trim(),
            smartModel = config.smartModel.trim().ifBlank { config.fastModel.trim() },
        )
        prefs.edit().putString(KEY_LLM_CONFIG, json.encodeToString(LlmConfig.serializer(), normalized)).apply()
        _config.value = normalized
    }

    private fun readStored(): LlmConfig {
        val raw = prefs.getString(KEY_LLM_CONFIG, null) ?: return LlmConfig()
        return runCatching { json.decodeFromString(LlmConfig.serializer(), raw) }.getOrDefault(LlmConfig())
    }

    companion object {
        private const val KEY_LLM_CONFIG = "llm_config_json"
    }
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `live_playlists` (
                    `id` TEXT NOT NULL,
                    `label` TEXT NOT NULL,
                    `sourceUrl` TEXT NOT NULL,
                    `epgUrl` TEXT NOT NULL,
                    `channelsJson` TEXT NOT NULL,
                    `channelCount` INTEGER NOT NULL,
                    `updatedAtEpochMs` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent(),
            )
        }
    }

    @Provides
    @Singleton
    fun provideTvaDatabase(@ApplicationContext context: Context): TvaDatabase =
        Room.databaseBuilder(context, TvaDatabase::class.java, "tva_sacred_timeline.db")
            .addMigrations(MIGRATION_1_2)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()

    @Provides
    fun provideTimelineSnapshotDao(db: TvaDatabase): TimelineSnapshotDao = db.timelineSnapshotDao()

    @Provides
    fun provideSiteHealthDao(db: TvaDatabase): SiteHealthDao = db.siteHealthDao()

    @Provides
    fun provideWatchHistoryDao(db: TvaDatabase): WatchHistoryDao = db.watchHistoryDao()

    @Provides
    fun provideSubtitleCacheDao(db: TvaDatabase): SubtitleCacheDao = db.subtitleCacheDao()

    @Provides
    fun provideQuickJsSpiderDao(db: TvaDatabase): QuickJsSpiderDao = db.quickJsSpiderDao()

    @Provides
    fun provideLivePlaylistDao(db: TvaDatabase): LivePlaylistDao = db.livePlaylistDao()
}
