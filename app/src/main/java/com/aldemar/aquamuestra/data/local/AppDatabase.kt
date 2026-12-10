package com.aldemar.aquamuestra.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

/**
 * Base de datos local de la app (archivo "aquamuestra.db").
 * Se crea una sola instancia para toda la app (singleton).
 */
@Database(
    entities = [MuestraEntity::class],
    // v2: se agregan comentarioRevision y revisadoPor a "muestras".
    // v3: se agregan conteoMarcas, ajusteManual y marcasJson (conteo asistido).
    version = 4,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun muestraDao(): MuestraDao

    companion object {
        private val MIGRACION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE muestras ADD COLUMN comentarioRevision TEXT")
                db.execSQL("ALTER TABLE muestras ADD COLUMN revisadoPor TEXT")
            }
        }

        private val MIGRACION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE muestras ADD COLUMN conteoMarcas INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE muestras ADD COLUMN ajusteManual INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE muestras ADD COLUMN marcasJson TEXT")
                db.execSQL("UPDATE muestras SET ajusteManual = cantidad")
            }
        }

        private val MIGRACION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE muestras ADD COLUMN pesoGramos INTEGER")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "aquamuestra.db"
                )
                    // Migraciones: actualizar la app no borra las muestras pendientes.
                    .addMigrations(MIGRACION_1_2, MIGRACION_2_3, MIGRACION_3_4)
                    .build().also { INSTANCE = it }
            }
    }
}
