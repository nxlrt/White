package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.example.domain.CompanionMood
import com.example.domain.MemorySource
import com.example.domain.ObjectCategory
import com.example.domain.WorldMap

class SimulationTypeConverters {
    @TypeConverter fun fromWorldMap(v: WorldMap): String = v.name
    @TypeConverter fun toWorldMap(v: String): WorldMap = WorldMap.valueOf(v)

    @TypeConverter fun fromMood(v: CompanionMood): String = v.name
    @TypeConverter fun toMood(v: String): CompanionMood = CompanionMood.valueOf(v)

    @TypeConverter fun fromCategory(v: ObjectCategory): String = v.name
    @TypeConverter fun toCategory(v: String): ObjectCategory = ObjectCategory.valueOf(v)

    @TypeConverter fun fromSource(v: MemorySource): String = v.name
    @TypeConverter fun toSource(v: String): MemorySource = MemorySource.valueOf(v)
}

@Database(
    entities = [
        WorldObjectEntity::class,
        LearnedMemoryEntity::class,
        DialogueTurnEntity::class,
        CompanionProfileEntity::class
    ],
    version = 1,
    exportSchema = false
)
@TypeConverters(SimulationTypeConverters::class)
abstract class SimulationDatabase : RoomDatabase() {
    abstract fun simulationDao(): SimulationDao

    companion object {
        @Volatile
        private var INSTANCE: SimulationDatabase? = null

        fun getInstance(context: Context): SimulationDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SimulationDatabase::class.java,
                    "white_void_simulation.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
