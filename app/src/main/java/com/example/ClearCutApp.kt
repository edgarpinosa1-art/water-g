package com.example

import android.app.Application
import com.example.data.local.ClearCutDatabase
import com.example.data.local.ClearCutRepository
import com.example.engine.mega.MegaApiClient
import com.example.engine.mega.MegaTurboDownloader
import com.example.engine.social.HttpTurboDownloader
import com.example.engine.social.SocialMediaExtractor
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class ClearCutApp : Application() {
    val database: ClearCutDatabase by lazy {
        ClearCutDatabase.getInstance(this)
    }

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    val repository: ClearCutRepository by lazy {
        ClearCutRepository(
            context = this,
            downloadDao = database.downloadDao(),
            vaultDao = database.vaultDao()
        )
    }

    val megaApiClient: MegaApiClient by lazy {
        MegaApiClient(okHttpClient)
    }

    val megaTurboDownloader: MegaTurboDownloader by lazy {
        MegaTurboDownloader(
            context = this,
            okHttpClient = okHttpClient,
            megaApiClient = megaApiClient,
            repository = repository
        )
    }

    val socialMediaExtractor: SocialMediaExtractor by lazy {
        SocialMediaExtractor(okHttpClient)
    }

    val httpTurboDownloader: HttpTurboDownloader by lazy {
        HttpTurboDownloader(
            okHttpClient = okHttpClient,
            repository = repository
        )
    }
}
