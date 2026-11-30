package com.poyka.ripdpi.service.provider.xray

import com.poyka.ripdpi.data.xray.XrayProfile
import com.poyka.ripdpi.data.xray.XrayProviderSelectionRecord

/** Secret-bearing snapshot read atomically after journal recovery; never log its profile. */
internal class XraySelectedProfile(
    val selection: XrayProviderSelectionRecord,
    val profile: XrayProfile?,
)
