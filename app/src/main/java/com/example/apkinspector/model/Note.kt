package com.example.apkinspector.model

/**
 * An analyst note attached to one package, stored on the notes REST server.
 * Gson maps JSON fields to these properties by name, so the names must match the JSON.
 * id is null until the server assigns one (POST response).
 */
data class Note(
    val id: Int? = null,
    val packageName: String = "",
    val title: String = "",
    val body: String = "",
    val pinned: Boolean = false,
    val updatedAt: Long = 0L
)
