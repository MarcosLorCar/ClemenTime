package com.marcoslorcar.clementime.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [Subject::class, ClassSlot::class, Exam::class],
    version = 3,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun scheduleDao(): ScheduleDao

    companion object {
        val MIGRATION_1_2 =
            object : androidx.room.migration.Migration(1, 2) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE subjects ADD COLUMN semester INTEGER NOT NULL DEFAULT 1")
                }
            }

        val MIGRATION_2_3 =
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `exams` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `subjectId` INTEGER NOT NULL,
                            `convocatoria` TEXT NOT NULL,
                            `date` TEXT NOT NULL,
                            `startTime` TEXT NOT NULL,
                            `rooms` TEXT NOT NULL,
                            `notes` TEXT NOT NULL DEFAULT '',
                            `isFromRemote` INTEGER NOT NULL,
                            `remoteKey` TEXT,
                            `isHidden` INTEGER NOT NULL DEFAULT 0,
                            FOREIGN KEY(`subjectId`) REFERENCES `subjects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                        )
                        """
                            .trimIndent()
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_exams_subjectId` ON `exams` (`subjectId`)")
                    db.execSQL(
                        "CREATE UNIQUE INDEX IF NOT EXISTS `index_exams_subjectId_remoteKey` ON `exams` (`subjectId`, `remoteKey`)"
                    )
                }
            }
    }
}
