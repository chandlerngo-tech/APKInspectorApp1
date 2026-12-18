package com.example.apkinspector.data.remote

import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Path

/**
 * F-Droid's public catalog API (no key needed).
 * Example: GET https://f-droid.org/api/v1/packages/org.fdroid.fdroid
 * Returns 404 when the package is not in the F-Droid catalog, so the call
 * returns Response<T> to let the repository read the status code.
 */
interface FDroidApi {

    @GET("api/v1/packages/{packageName}")
    suspend fun getPackage(
        @Path("packageName") packageName: String
    ): Response<FDroidPackageDto>
}

/** JSON shape of the F-Droid response. Field names must match the JSON keys. */
data class FDroidPackageDto(
    val packageName: String?,
    val suggestedVersionCode: Long?,
    val packages: List<FDroidVersionDto>?
)

data class FDroidVersionDto(
    val versionName: String?,
    val versionCode: Long?
)
