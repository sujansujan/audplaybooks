package com.example.myapplication.data.local

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver

class SQLDelightDatabaseFactory(private val context: Context) {

    private val lazyDriver: SqlDriver by lazy {
        AndroidSqliteDriver(
            schema = AudiobookDatabase.Schema,
            context = context,
            name = "audiobooks.db",
        )
    }

    private val lazyDatabase: AudiobookDatabase by lazy { AudiobookDatabase(lazyDriver) }

    fun getDatabase(): AudiobookDatabase = lazyDatabase
}
