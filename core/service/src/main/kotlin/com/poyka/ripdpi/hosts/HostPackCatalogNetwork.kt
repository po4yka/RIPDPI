package com.poyka.ripdpi.hosts

import com.poyka.ripdpi.service.platform.io.OwnedTlsClientFactory
import com.poyka.ripdpi.service.platform.io.readBoundedBytes
import com.poyka.ripdpi.service.platform.io.withBoundedBody
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Streaming
import retrofit2.http.Url
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private interface HostPackCatalogDownloadApi {
    @Streaming
    @GET("runetfreedom/russia-blocked-geosite/release/manifest.json")
    suspend fun downloadManifest(): Response<ResponseBody>

    @Streaming
    @GET
    suspend fun downloadCatalog(
        @Url url: String,
    ): Response<ResponseBody>
}

@Singleton
class DefaultHostPackCatalogDownloadService
    @Inject
    constructor(
        private val tlsClientFactory: OwnedTlsClientFactory,
    ) : HostPackCatalogDownloadService {
        override suspend fun downloadManifest(): String =
            api(authority = hostPackCatalogBaseUrl.authorityFromUrl(), maxBytes = HostPackManifestMaxBytes)
                .downloadManifest()
                .requireBodyText()

        override suspend fun downloadCatalog(
            url: String,
            target: File,
        ): String =
            api(authority = url.authorityFromUrl(), maxBytes = HostPackCatalogMaxBytes)
                .downloadCatalog(url)
                .requireSuccessfulBody()
                .writeBoundedHostPackBody(target, HostPackCatalogMaxBytes)

        private fun api(
            authority: String?,
            maxBytes: Long,
        ): HostPackCatalogDownloadApi =
            Retrofit
                .Builder()
                .baseUrl(hostPackCatalogBaseUrl)
                .client(
                    tlsClientFactory.createForAuthority(authority = authority) {
                        connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
                        readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
                        callTimeout(callTimeoutSeconds, TimeUnit.SECONDS)
                        addInterceptor { chain ->
                            chain
                                .proceed(
                                    chain
                                        .request()
                                        .newBuilder()
                                        .header("User-Agent", hostPackCatalogUserAgent)
                                        .build(),
                                ).withBoundedBody(chain.call(), maxBytes, "Host pack")
                        }
                    },
                ).build()
                .create(HostPackCatalogDownloadApi::class.java)
    }

@Module
@InstallIn(SingletonComponent::class)
abstract class HostPackCatalogNetworkModule {
    @Binds
    @Singleton
    abstract fun bindHostPackCatalogDownloadService(
        service: DefaultHostPackCatalogDownloadService,
    ): HostPackCatalogDownloadService
}

private const val connectTimeoutSeconds = 20L
private const val readTimeoutSeconds = 90L
private const val callTimeoutSeconds = 120L

const val hostPackCatalogBaseUrl = "https://raw.githubusercontent.com/"
const val hostPackCatalogUserAgent = "RIPDPI host-pack catalog"

private fun String.authorityFromUrl(): String? = runCatching { URI(this).host }.getOrNull()

// The upstream geosite.dat is about 74 MB. It streams to a cache file; the cap keeps headroom but
// stops a runaway body from filling the disk.
private const val HostPackCatalogMaxBytes = 128L * 1024L * 1024L
private const val HostPackManifestMaxBytes = 1024L * 1024L

private fun Response<ResponseBody>.requireBodyText(): String =
    String(requireSuccessfulBody().readBoundedHostPackBody(HostPackManifestMaxBytes), Charsets.UTF_8)

internal fun ResponseBody.readBoundedHostPackBody(maxBytes: Long): ByteArray =
    use { body ->
        if (body.contentLength() > maxBytes) throw IOException("Host pack download exceeds the size limit")
        readBoundedBytes(body.byteStream(), maxBytes)
    }

/** Streams the body into [target] under [maxBytes] and returns its SHA-256; the body never sits in memory. */
internal fun ResponseBody.writeBoundedHostPackBody(
    target: File,
    maxBytes: Long,
): String =
    use { body ->
        if (body.contentLength() > maxBytes) throw IOException("Host pack download exceeds the size limit")
        target.outputStream().use { output -> body.byteStream().copyToAndDigest(output, maxBytes) }
    }

private fun Response<ResponseBody>.requireSuccessfulBody(): ResponseBody {
    if (isSuccessful) {
        body()?.let { return it }
    }
    throw IOException("Remote request failed with HTTP ${code()} for ${raw().request.url}")
}
