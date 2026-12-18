package com.example.apkinspector.data.remote

import com.example.apkinspector.BuildConfig
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/** Builds one Retrofit instance per base URL; created lazily the first time it's used. */
object RetrofitInstance {

    private const val FDROID_BASE_URL = "https://f-droid.org/"

    val fdroidApi: FDroidApi by lazy {
        Retrofit.Builder()
            .baseUrl(FDROID_BASE_URL)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(FDroidApi::class.java)
    }

    val notesBaseUrl: String = BuildConfig.NOTES_BASE_URL

    val notesApi: NotesApi by lazy {
        Retrofit.Builder()
            .baseUrl(notesBaseUrl)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(NotesApi::class.java)
    }
}
