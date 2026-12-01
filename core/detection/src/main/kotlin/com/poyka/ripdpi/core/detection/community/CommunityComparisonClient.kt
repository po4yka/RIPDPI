@file:Suppress("MagicNumber", "TooGenericExceptionCaught")

package com.poyka.ripdpi.core.detection.community

import com.poyka.ripdpi.core.detection.DetectionHistoryRepository
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.serialization.RipDpiJson
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class CommunityComparisonClient internal constructor(
    private val client: OkHttpClient,
    private val dispatchers: AppCoroutineDispatchers,
) {
    constructor(dispatchers: AppCoroutineDispatchers) : this(defaultClient(), dispatchers)

    private val json = RipDpiJson

    suspend fun fetchStats(githubUrl: String): Result<CommunityStats> =
        withContext(dispatchers.io) {
            if (githubUrl.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("Community stats URL not configured"),
                )
            }
            try {
                val request =
                    Request
                        .Builder()
                        .url(githubUrl)
                        .get()
                        .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(Exception("HTTP ${response.code}"))
                    }
                    val responseBody = response.body.string()
                    val body =
                        responseBody.takeIf(String::isNotBlank)
                            ?: return@withContext Result.failure(
                                IllegalStateException("Community stats response body was empty"),
                            )
                    Result.success(json.decodeFromString<CommunityStats>(body))
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Result.failure(e)
            }
        }

    companion object {
        private fun defaultClient(): OkHttpClient =
            OkHttpClient
                .Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .build()

        suspend fun computeLocalStats(historyStore: DetectionHistoryRepository): CommunityStats {
            val entries = historyStore.loadLatest(count = 50).filter { it.measurementsComplete }
            if (entries.isEmpty()) return CommunityStats(isLocalOnly = true)

            val verdictDist = entries.groupingBy { it.verdict }.eachCount()
            val avgScore = entries.map { it.stealthScore }.average()

            return CommunityStats(
                totalReports = entries.size,
                verdictDistribution = verdictDist,
                averageStealthScore = avgScore,
                isLocalOnly = true,
            )
        }
    }
}
