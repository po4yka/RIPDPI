package com.poyka.ripdpi.ui.screens.settings.main

internal data class ProfileAddressInput(
    val host: String = "",
    val ip: String = "",
    val port: String = "443",
    val protocol: String = "tls",
)
