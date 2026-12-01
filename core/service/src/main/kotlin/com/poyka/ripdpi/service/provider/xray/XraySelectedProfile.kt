package com.poyka.ripdpi.service.provider.xray

import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord
import com.poyka.ripdpi.data.xray.XrayProfile

internal class XraySelectedProfile(
    val selection: XrayProviderSelectionRecord,
    val profile: XrayProfile?,
)
