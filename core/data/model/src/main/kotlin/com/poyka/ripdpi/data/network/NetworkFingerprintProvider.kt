package com.poyka.ripdpi.data.network

interface NetworkFingerprintProvider {
    fun capture(): NetworkFingerprint?
}
