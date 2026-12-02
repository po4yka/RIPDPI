package com.poyka.ripdpi.ui.screens.connection.servers

import com.poyka.ripdpi.ui.components.inputs.matchesProfileQuery
import com.poyka.ripdpi.ui.feature.connection.relay.RelayProfileUiState

internal fun filterRelayProfiles(
    profiles: List<RelayProfileUiState>,
    query: String,
    kind: String?,
): List<RelayProfileUiState> =
    profiles.filter { profile ->
        (kind == null || profile.kind == kind) &&
            matchesProfileQuery(
                query,
                listOf(
                    profile.id,
                    profile.kind,
                    profile.kindLabel,
                    profile.operatorName,
                    profile.jurisdiction,
                    profile.selectorLabel,
                    profile.trustLabel,
                ),
            )
    }
