package com.example.apkinspector.model

/** The signed-in Firebase user, reduced to what the UI needs. */
data class AuthUser(
    val uid: String,
    val email: String?
)
