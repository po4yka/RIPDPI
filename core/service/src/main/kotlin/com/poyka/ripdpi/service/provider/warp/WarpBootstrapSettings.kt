package com.poyka.ripdpi.service.provider.warp

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.proto.AppSettings

internal suspend fun AppSettingsRepository.bootstrapSettings(): AppSettings =
    snapshot()
        .toBuilder()
        .setWsTunnelEnabled(false)
        .setWsTunnelMode("off")
        .setWsTunnelFakeSni("")
        .setWsTunnelAllowInsecureSni(false)
        .setWsTunnelWorkerUrl("")
        .setWsTunnelWorkerCredentialRef("")
        .build()
