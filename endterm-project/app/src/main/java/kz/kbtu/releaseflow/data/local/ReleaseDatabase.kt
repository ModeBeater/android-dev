package kz.kbtu.releaseflow.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The Room database. One instance per process (`getDatabase`), created lazily on first use.
 *
 * Schema history — every step has a [Migration], so an installed app keeps its data:
 *   1  HW3 schema (apps, releases, tracks, stage_events, checklist_items, store_listings)
 *   2  apps.ciProject — the GitLab project of an app
 *   3–6 no schema change (development builds that re-seeded demo data; kept so those installs upgrade)
 *   7  stage_events.actor — who moved a track (the signed-in user, the sync worker, the GitLab import)
 */
@Database(
    entities = [
        AppEntity::class,
        ReleaseEntity::class,
        TrackEntity::class,
        StageEventEntity::class,
        ChecklistItemEntity::class,
        StoreListingEntity::class,
    ],
    version = 7,
    exportSchema = false,
)
abstract class ReleaseDatabase : RoomDatabase() {

    abstract fun releaseDao(): ReleaseDao

    companion object {
        @Volatile
        private var instance: ReleaseDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE apps ADD COLUMN ciProject TEXT")
            }
        }

        /** Versions 2 → 6 only re-seeded demo data; the tables did not change. */
        private fun noOp(from: Int) = object : Migration(from, from + 1) {
            override fun migrate(db: SupportSQLiteDatabase) = Unit
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE stage_events ADD COLUMN actor TEXT")
            }
        }

        fun getDatabase(context: Context): ReleaseDatabase =
            instance ?: synchronized(this) {
                Room.databaseBuilder(context.applicationContext, ReleaseDatabase::class.java, "releaseflow.db")
                    .addMigrations(MIGRATION_1_2, noOp(2), noOp(3), noOp(4), noOp(5), MIGRATION_6_7)
                    .build()
                    .also { instance = it }
            }
    }
}
