package com.example.apkinspector.data.remote

import com.example.apkinspector.model.Note
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * CRUD endpoints of the notes REST server (json-server, see notes-server/README.md).
 *
 *   Create -> POST   /notes
 *   Read   -> GET    /notes?packageName=...&_sort=updatedAt&_order=desc
 *   Update -> PUT    /notes/{id}   (replace the whole note)
 *          -> PATCH  /notes/{id}   (change only the fields sent)
 *   Delete -> DELETE /notes/{id}
 */
interface NotesApi {

    @GET("notes")
    suspend fun getNotes(
        @Query("packageName") packageName: String,
        @Query("_sort") sortBy: String = "updatedAt",
        @Query("_order") order: String = "desc"
    ): List<Note>

    @POST("notes")
    suspend fun createNote(@Body note: Note): Note

    @PUT("notes/{id}")
    suspend fun replaceNote(
        @Path("id") id: Int,
        @Body note: Note
    ): Note

    @PATCH("notes/{id}")
    suspend fun updatePinned(
        @Path("id") id: Int,
        @Body change: PinnedPatch
    ): Note

    /** No body comes back; Response<Unit> exposes the status code (200 / 204). */
    @DELETE("notes/{id}")
    suspend fun deleteNote(@Path("id") id: Int): Response<Unit>
}

/** PATCH body: only the field being changed is sent. */
data class PinnedPatch(
    val pinned: Boolean,
    val updatedAt: Long
)
