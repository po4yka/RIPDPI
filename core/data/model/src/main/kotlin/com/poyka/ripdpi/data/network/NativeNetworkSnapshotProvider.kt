package com.poyka.ripdpi.data.network

interface NativeNetworkSnapshotProvider {
    fun capture(): NativeNetworkSnapshot
}
