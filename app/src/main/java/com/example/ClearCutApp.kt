package com.example

import android.app.Application
import com.example.data.local.ClearCutLocalDbHelper
import com.example.data.local.ClearCutRepository
import com.example.engine.mega.MegaApiClient
import com.example.engine.mega.MegaTurboDownloader
import com.example.engine.social.HttpTurboDownloader
import com.example.engine.social.SocialMediaExtractor
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class ClearCutApp : Application() {
    val dbHelper: ClearCutLocalDbHelper by lazy {
        ClearCutLocalDbHelper.getInstance(this)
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
            dbHelper = dbHelper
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

    val onnxMiganInpainter: com.example.engine.ai.OnnxMiganInpainter by lazy {
        com.example.engine.ai.OnnxMiganInpainter(
            context = this,
            okHttpClient = okHttpClient
        )
    }

    val geminiImageInpainter: com.example.engine.ai.GeminiImageInpainter by lazy {
        com.example.engine.ai.GeminiImageInpainter()
    }

    val geminiSongArchitect: com.example.engine.music.GeminiSongArchitect by lazy {
        com.example.engine.music.GeminiSongArchitect()
    }

    val audioSynthEngine: com.example.engine.music.AudioSynthEngine by lazy {
        com.example.engine.music.AudioSynthEngine()
    }
}
