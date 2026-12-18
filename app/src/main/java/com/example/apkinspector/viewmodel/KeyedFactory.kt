package com.example.apkinspector.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.apkinspector.di.AppContainer
import com.example.apkinspector.di.appContainer

/**
 * Factory for analysis ViewModels: they all need the navigation arguments
 * (SavedStateHandle) and something from the AppContainer.
 */
inline fun <reified VM : ViewModel> keyedFactory(
    crossinline create: (SavedStateHandle, AppContainer) -> VM
): ViewModelProvider.Factory = viewModelFactory {
    initializer { create(createSavedStateHandle(), appContainer()) }
}

fun SavedStateHandle.requireArg(name: String): String =
    checkNotNull(get<String>(name)) { "Missing navigation argument $name" }
