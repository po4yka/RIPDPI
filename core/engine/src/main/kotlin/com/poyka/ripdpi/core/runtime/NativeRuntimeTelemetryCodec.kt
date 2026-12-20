package com.poyka.ripdpi.core.runtime

import com.poyka.ripdpi.core.ProxyForwardingEvidence
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.NativeRuntimeTelemetrySchemaVersion
import kotlinx.serialization.json.Json

internal fun Json.decodeNativeRuntimeSnapshot(payload: String): NativeRuntimeSnapshot =
    decodeFromString(NativeRuntimeSnapshot.serializer(), payload).also { snapshot ->
        require(snapshot.schemaVersion == NativeRuntimeTelemetrySchemaVersion) {
            "Unsupported native runtime telemetry schema version: ${snapshot.schemaVersion}"
        }
    }

internal fun Json.decodeProxyForwardingEvidence(payload: String): ProxyForwardingEvidence =
    decodeFromString(ProxyForwardingEvidence.serializer(), payload)
