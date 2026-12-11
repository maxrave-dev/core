package com.maxrave.data.db

import androidx.room.Room
import androidx.room.RoomDatabase
import com.maxrave.common.DB_NAME
import com.maxrave.data.io.appDataDirectory

actual fun getDatabaseBuilder(converters: Converters): RoomDatabase.Builder<MusicDatabase> {
    val dbFilePath = appDataDirectory() + "/$DB_NAME"
    return Room.databaseBuilder<MusicDatabase>(
        name = dbFilePath,
    ).addTypeConverter(converters)
}

actual fun getDatabasePath(): String {
    return appDataDirectory() + "/$DB_NAME"
}