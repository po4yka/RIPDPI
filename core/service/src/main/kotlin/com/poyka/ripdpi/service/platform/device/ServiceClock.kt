package com.poyka.ripdpi.service.platform.device

internal interface ServiceClock {
    fun nowMillis(): Long
}

internal object SystemServiceClock : ServiceClock {
    override fun nowMillis(): Long = System.currentTimeMillis()
}
