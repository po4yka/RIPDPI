package com.poyka.ripdpi.ui.screens.diagnostics.tools.nodecheck

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant

internal fun LazyListScope.nodeAddressCheckItem(onOpenNodeAddressCheck: () -> Unit) {
    item {
        RipDpiCard(variant = RipDpiCardVariant.Tonal, onClick = onOpenNodeAddressCheck) {
            Text(
                text = stringResource(R.string.title_node_address_check),
                style = RipDpiThemeTokens.type.bodyEmphasis,
                color = RipDpiThemeTokens.colors.foreground,
            )
        }
    }
}
