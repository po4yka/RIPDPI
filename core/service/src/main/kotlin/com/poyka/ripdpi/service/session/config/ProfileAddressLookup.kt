package com.poyka.ripdpi.service.session.config

import android.content.Context
import com.poyka.ripdpi.core.RipDpiProxyCmdPreferences
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.runtime.probe.ProfileAddressNativeBindings
import com.poyka.ripdpi.core.storage.resolveGeoDatabasePaths
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.service.packetbackend.PacketBackendRuntime
import com.poyka.ripdpi.service.session.ProxySessionSecretResolver
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import com.poyka.ripdpi.core.routing.ProfileAddressResult as NativeProfileAddressResult

typealias ProfileAddressResult = NativeProfileAddressResult

class ProfileAddressLookup
    @Inject
    internal constructor(
        @ApplicationContext private val context: Context,
        private val settingsRepository: AppSettingsRepository,
        private val secrets: ProxySessionSecretResolver,
        private val packetBackend: PacketBackendRuntime,
        private val dispatchers: AppCoroutineDispatchers,
    ) {
        suspend fun evaluate(
            host: String?,
            ip: String?,
            port: Int,
            protocol: String,
        ): ProfileAddressResult =
            withContext(dispatchers.io) {
                try {
                    val settings = settingsRepository.settings.first()
                    val geo = resolveGeoDatabasePaths(context)
                    val config =
                        if (settings.enableCmdSettings) {
                            if (!packetBackend.acceptsCommandLine(settings.cmdArgs)) {
                                return@withContext ProfileAddressResult("invalidConfig")
                            }
                            RipDpiProxyCmdPreferences(
                                settings.cmdArgs,
                                hostAutolearnStorePath = null,
                                runtimeContext = null,
                                geoipDbPath = geo.geoipDbPath,
                                geositeDbPath = geo.geositeDbPath,
                            )
                        } else {
                            RipDpiProxyUIPreferences.fromSettings(
                                settings,
                                workerBearer = secrets.currentBearer(settings),
                                geoipDbPath = geo.geoipDbPath,
                                geositeDbPath = geo.geositeDbPath,
                            )
                        }
                    ProfileAddressNativeBindings.evaluate(config.toNativeConfigJson(), host, ip, port, protocol)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: LinkageError) {
                    ProfileAddressResult("unavailable")
                } catch (_: IOException) {
                    ProfileAddressResult("unavailable")
                } catch (_: RuntimeException) {
                    ProfileAddressResult("unavailable")
                }
            }
    }
