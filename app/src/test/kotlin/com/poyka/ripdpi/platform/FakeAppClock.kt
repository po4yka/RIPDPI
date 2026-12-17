package com.poyka.ripdpi.platform

class FakeAppClock(
    var wall: Long = 0L,
    var elapsed: Long = 0L,
    var nanos: Long = 0L,
) : AppClock {
    override fun wallMillis(): Long = wall

    override fun elapsedRealtimeMillis(): Long = elapsed

    override fun nanoTime(): Long = nanos
}
