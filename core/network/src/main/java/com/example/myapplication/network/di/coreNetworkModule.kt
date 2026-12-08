package com.example.myapplication.network.di

import android.util.Log
import com.example.myapplication.network.TokenBucketRateLimiter
import com.example.myapplication.network.enrichment.EnrichmentCache
import com.example.myapplication.network.enrichment.EnrichmentHttp
import com.example.myapplication.network.enrichment.GoogleBooksClient
import com.example.myapplication.network.enrichment.ITunesClient
import com.example.myapplication.network.enrichment.OpenLibraryClient
import com.example.myapplication.network.enrichment.ProviderGate
import com.example.myapplication.network.ids.WikidataClient
import com.phnem.vetro.network.BuildConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.UserAgent
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.Logging
import io.ktor.serialization.kotlinx.json.json
import java.io.File
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val coreNetworkModule = module {
    single<OkHttpClient> { OkHttpClient.Builder().build() }

    single {
        HttpClient(OkHttp) {
            engine { preconfigured = get<OkHttpClient>() }
            install(HttpCookies) {
                storage = AcceptAllCookiesStorage()
            }
            install(ContentNegotiation) {
                json(Json {
                    ignoreUnknownKeys = true
                })
            }
            install(UserAgent) {
                agent = AUDPLAYBOOKS_USER_AGENT
            }
            if (BuildConfig.DEBUG) {
                install(Logging) {
                    level = LogLevel.INFO
                    logger = object : Logger {
                        override fun log(message: String) {
                            Log.d("Ktor", message)
                        }
                    }
                }
            }
            install(HttpTimeout) {
                requestTimeoutMillis = 60_000
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 30_000
            }
        }
    }

    single { EnrichmentCache(File(androidContext().cacheDir, "enrichment")) }
    single { ProviderGate() }
    single { EnrichmentHttp(get<HttpClient>(), get(), get()) }
    single { OpenLibraryClient(get(), TokenBucketRateLimiter(maxTokens = 3.0, refillTokensPerSecond = 1.0)) }
    single { GoogleBooksClient(get(), TokenBucketRateLimiter(maxTokens = 2.0, refillTokensPerSecond = 1.0)) }
    single { ITunesClient(get(), TokenBucketRateLimiter(maxTokens = 3.0, refillTokensPerSecond = 0.3)) }
    single { WikidataClient(get(), TokenBucketRateLimiter(maxTokens = 2.0, refillTokensPerSecond = 1.0)) }
}

const val AUDPLAYBOOKS_USER_AGENT = "AudPlayBooks/1.0 (https://github.com/sujansujan/audplaybooks)"
