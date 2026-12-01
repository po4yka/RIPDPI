package com.poyka.ripdpi.diagnostics.evidence.runtime.exit

import com.poyka.ripdpi.data.diagnostics.schema.telemetry.NativeSessionEventEntity
import com.poyka.ripdpi.diagnostics.evidence.runtime.toKeyValueTokens

internal fun NativeSessionEventEntity.toKeyValueTokens(): Map<String, String> = message.toKeyValueTokens()
