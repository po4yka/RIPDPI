package com.poyka.ripdpi.diagnostics.application.home.stage

import com.poyka.ripdpi.diagnostics.model.home.HomeBufferbloatResult
import com.poyka.ripdpi.diagnostics.model.home.HomeDnsCharacterization
import com.poyka.ripdpi.diagnostics.model.home.HomeNetworkCharacterSummary
import com.poyka.ripdpi.diagnostics.model.home.HomeRoutingSanitySummary

interface HomeAnalysisAugmentationSource {
    suspend fun networkCharacter(): HomeNetworkCharacterSummary?

    suspend fun routingSanity(): HomeRoutingSanitySummary?

    suspend fun bufferbloat(): HomeBufferbloatResult?

    suspend fun dnsCharacterization(): HomeDnsCharacterization?
}
