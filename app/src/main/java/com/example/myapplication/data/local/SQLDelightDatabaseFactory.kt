package com.example.myapplication.data.local

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver

class SQLDelightDatabaseFactory(private val context: Context) {

    private val lazyDriver: SqlDriver by lazy {
        AndroidSqliteDriver(
            schema = AudiobookDatabase.Schema,
            context = context,
            name = "audiobooks.db",
            callback = object : AndroidSqliteDriver.Callback(AudiobookDatabase.Schema) {
                override fun onConfigure(db: SupportSQLiteDatabase) {
                    super.onConfigure(db)
                    db.enableWriteAheadLogging()
                    db.setForeignKeyConstraintsEnabled(true)
                }

                override fun onOpen(db: SupportSQLiteDatabase) {
                    super.onOpen(db)
                    db.query("PRAGMA busy_timeout = 5000").close()
                    db.query("PRAGMA synchronous = NORMAL").close()
                }
            },
        )
    }

    private val lazyDatabase: AudiobookDatabase by lazy { AudiobookDatabase(lazyDriver) }

    fun getDatabase(): AudiobookDatabase = lazyDatabase
}
