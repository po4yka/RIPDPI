package com.poyka.ripdpi.diagnostics

import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperConfigDiffEntry
import com.poyka.ripdpi.proto.AppSettings

@Suppress("UNUSED_PARAMETER")
internal fun distributionDeveloperConfigDiff(
    settings: AppSettings,
    defaults: AppSettings,
): DeveloperConfigDiffEntry? = null
