package com.poyka.ripdpi.ui.screens.status.state

import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.service.telemetry.snapshot.observedQualityRuntime

/** Home and Connection Health use the same observed quality source. */
internal fun resolveConnectionQuality(telemetry: ServiceTelemetrySnapshot) = telemetry.observedQualityRuntime()
