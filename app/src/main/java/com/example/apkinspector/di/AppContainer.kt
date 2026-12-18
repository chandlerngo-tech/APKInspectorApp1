package com.example.apkinspector.di

import android.content.Context
import com.example.apkinspector.data.AnalysisHistoryRepository
import com.example.apkinspector.data.ApkExporter
import com.example.apkinspector.data.ApkWorkspace
import com.example.apkinspector.data.AuthRepository
import com.example.apkinspector.data.DeviceInstalledAppRepository
import com.example.apkinspector.data.FDroidRepository
import com.example.apkinspector.data.FirebaseAuthRepository
import com.example.apkinspector.data.FirestoreHistoryRepository
import com.example.apkinspector.data.InstalledAppRepository
import com.example.apkinspector.data.LocalHistoryRepository
import com.example.apkinspector.data.NetworkFDroidRepository
import com.example.apkinspector.data.NetworkNotesRepository
import com.example.apkinspector.data.NotesRepository
import com.example.apkinspector.data.RoomHistoryRepository
import com.example.apkinspector.data.RuntimeRepository
import com.example.apkinspector.data.local.AppDatabase
import com.example.apkinspector.data.remote.RetrofitInstance

/**
 * Creates each repository once and hands it to the ViewModels that need it.
 * ViewModels receive repositories through their constructors, so they never
 * build data sources themselves and can be tested with fakes.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val installedAppRepository: InstalledAppRepository =
        DeviceInstalledAppRepository(appContext)

    /** Shared cache of APK analyses (archive, manifest, DEX, native). */
    val workspace = ApkWorkspace(appContext)

    val apkExporter = ApkExporter(appContext)

    private val database: AppDatabase by lazy { AppDatabase.create(appContext) }

    val localHistoryRepository: LocalHistoryRepository by lazy {
        RoomHistoryRepository(database.analysisDao(), workspace)
    }

    val runtimeRepository: RuntimeRepository by lazy { RuntimeRepository(appContext) }

    val fdroidRepository: FDroidRepository by lazy {
        NetworkFDroidRepository(RetrofitInstance.fdroidApi)
    }

    val notesRepository: NotesRepository by lazy {
        NetworkNotesRepository(RetrofitInstance.notesApi, RetrofitInstance.notesBaseUrl)
    }

    val authRepository: AuthRepository = FirebaseAuthRepository(appContext)

    val historyRepository: AnalysisHistoryRepository by lazy {
        FirestoreHistoryRepository()
    }
}

/** Lets a ViewModel factory reach the AppContainer from CreationExtras. */
fun androidx.lifecycle.viewmodel.CreationExtras.appContainer(): AppContainer =
    (this[androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
        as com.example.apkinspector.ApkInspectorApplication).container
