package com.example.myapplication.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import com.example.myapplication.AppScope
import com.example.myapplication.data.local.SQLDelightDatabaseFactory
import com.example.myapplication.media.source.PlaybackSourceConfigStore
import com.example.myapplication.media.source.PlaybackSourceCredentialsStore
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.module

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings_prefs")

val databaseModule = module {
    single { AppScope() }
    single { SQLDelightDatabaseFactory(androidContext()) }
    single { get<SQLDelightDatabaseFactory>().getDatabase() }
    single<DataStore<Preferences>>(named("settings")) { androidContext().settingsDataStore }
    single<PlaybackSourceConfigStore> { PlaybackSourceCredentialsStore(androidContext()) }
}
