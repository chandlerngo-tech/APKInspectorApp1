package com.example.apkinspector.data

import com.example.apkinspector.data.remote.FDroidApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Result of looking a package up in the F-Droid catalog. */
sealed interface FDroidLookup {
    data class Listed(
        val suggestedVersionCode: Long?,
        val latestVersionName: String?,
        val publishedVersions: Int
    ) : FDroidLookup

    data object NotListed : FDroidLookup
}

interface FDroidRepository {
    suspend fun lookup(packageName: String): FDroidLookup
}

class NetworkFDroidRepository(
    private val api: FDroidApi
) : FDroidRepository {

    override suspend fun lookup(packageName: String): FDroidLookup =
        withContext(Dispatchers.IO) {
            val response = api.getPackage(packageName)

            when {
                response.code() == 404 -> FDroidLookup.NotListed

                !response.isSuccessful ->
                    error("F-Droid returned HTTP ${response.code()}")

                else -> {
                    val body = response.body()
                    val versions = body?.packages.orEmpty()
                    val suggested = body?.suggestedVersionCode

                    FDroidLookup.Listed(
                        suggestedVersionCode = suggested,
                        latestVersionName = versions
                            .firstOrNull { it.versionCode == suggested }?.versionName
                            ?: versions.firstOrNull()?.versionName,
                        publishedVersions = versions.size
                    )
                }
            }
        }
}
