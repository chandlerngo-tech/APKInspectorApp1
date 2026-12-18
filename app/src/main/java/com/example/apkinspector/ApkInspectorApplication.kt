package com.example.apkinspector

import android.app.Application
import com.example.apkinspector.di.AppContainer

/** Registered in AndroidManifest.xml (android:name); owns the app-wide AppContainer. */
class ApkInspectorApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
