package com.poyka.ripdpi.services

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.service.quicksettings.PendingIntentActivityWrapper
import androidx.core.service.quicksettings.TileServiceCompat
import com.poyka.ripdpi.AppStartupReadiness
import com.poyka.ripdpi.R
import com.poyka.ripdpi.activities.MainActivity
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.service.lifecycle.controller.ServiceController
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStateStore
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import javax.inject.Inject
import com.poyka.ripdpi.core.service.R as ServiceR

@AndroidEntryPoint
class QuickTileService :
    TileService(),
    QuickTileHost {
    @Inject
    lateinit var appSettingsRepository: AppSettingsRepository

    @Inject
    lateinit var appStartupReadiness: AppStartupReadiness

    @Inject
    lateinit var serviceController: ServiceController

    @Inject
    lateinit var serviceStateStore: ServiceStateStore

    @Inject
    lateinit var serviceStartPreflight: ServiceStartPreflight

    @Inject
    lateinit var hardKillSwitch: AndroidHardKillSwitchStateStore

    private var scope: CoroutineScope? = null
    private val actionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller by lazy {
        QuickTileController(
            appStartupReadiness = appStartupReadiness,
            appSettingsRepository = appSettingsRepository,
            serviceController = serviceController,
            serviceStateStore = serviceStateStore,
            serviceStartPreflight = serviceStartPreflight,
            hardKillSwitch = hardKillSwitch,
        )
    }

    override fun onStartListening() {
        scope?.cancel()
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        scope = newScope
        controller.onStartListening(host = this, scope = newScope)
    }

    override fun onStopListening() {
        controller.onStopListening()
        clearScope()
    }

    override fun onDestroy() {
        controller.onStopListening()
        clearScope()
        actionScope.cancel()
        super.onDestroy()
    }

    @SuppressLint("WrongConstant") // FLAG_IMMUTABLE is valid for PendingIntent but not in the compat wrapper's @IntDef
    override fun launchStartResolution() {
        TileServiceCompat.startActivityAndCollapse(
            this,
            PendingIntentActivityWrapper(
                this,
                0,
                MainActivity.createLaunchIntent(
                    this,
                    openHome = true,
                    requestStartConfiguredMode = true,
                ),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                false,
            ),
        )
    }

    override fun onClick() {
        unlockAndRun {
            controller.onClick(this, actionScope)
        }
    }

    override fun renderTileState(
        state: QuickTileVisualState,
        managedByAndroid: Boolean,
    ) {
        val tileState =
            when (state) {
                QuickTileVisualState.Active,
                QuickTileVisualState.Blocked,
                QuickTileVisualState.Reconnecting,
                -> Tile.STATE_ACTIVE

                QuickTileVisualState.Inactive -> Tile.STATE_INACTIVE

                QuickTileVisualState.Unavailable -> Tile.STATE_UNAVAILABLE
            }
        val localizedContext = ContextCompat.getContextForLanguage(this)
        qsTile.apply {
            this.state = tileState
            label =
                when (state) {
                    QuickTileVisualState.Blocked -> {
                        localizedContext.getString(ServiceR.string.vpn_traffic_blocked)
                    }

                    QuickTileVisualState.Reconnecting -> {
                        localizedContext.getString(
                            ServiceR.string.notification_status_reconnecting,
                        )
                    }

                    QuickTileVisualState.Active -> {
                        localizedContext.getString(R.string.qs_tile_label_connected)
                    }

                    else -> {
                        localizedContext.getString(R.string.qs_tile_label_disconnected)
                    }
                }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle =
                    if (managedByAndroid) {
                        localizedContext.getString(R.string.status_connection_actuator_action_android_managed)
                    } else {
                        when (state) {
                            QuickTileVisualState.Active,
                            QuickTileVisualState.Blocked,
                            QuickTileVisualState.Reconnecting,
                            -> {
                                localizedContext.getString(
                                    R.string.qs_tile_subtitle_tap_disconnect,
                                )
                            }

                            QuickTileVisualState.Inactive -> {
                                localizedContext.getString(
                                    R.string.qs_tile_subtitle_tap_connect,
                                )
                            }

                            QuickTileVisualState.Unavailable -> {
                                null
                            }
                        }
                    }
            }
            updateTile()
        }
    }

    override fun showStartFailure(senderName: String) {
        Toast
            .makeText(
                this,
                ContextCompat.getContextForLanguage(this).getString(R.string.failed_to_start, senderName),
                Toast.LENGTH_SHORT,
            ).show()
    }

    override fun vpnPermissionRequired(): Boolean = VpnService.prepare(this) != null

    private fun clearScope() {
        scope?.cancel()
        scope = null
    }
}
