package com.example.apkinspector.viewmodel

import kotlinx.coroutines.CancellationException

/** Loading / success / failure for one piece of data on a screen. */
sealed interface Async<out T> {
    data object Loading : Async<Nothing>
    data class Ready<T>(val value: T) : Async<T>
    data class Failed(val message: String) : Async<Nothing>

    val valueOrNull: T? get() = (this as? Ready<T>)?.value
}

/** Runs [block] and wraps the outcome; never swallows coroutine cancellation. */
suspend fun <T> asyncOf(block: suspend () -> T): Async<T> = try {
    Async.Ready(block())
} catch (e: CancellationException) {
    throw e
} catch (e: OutOfMemoryError) {
    Async.Failed("Not enough memory to analyze this part of the APK")
} catch (e: Exception) {
    Async.Failed(e.message ?: e.javaClass.simpleName)
}
