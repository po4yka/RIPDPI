package com.poyka.ripdpi.platform

import android.os.SystemClock
import androidx.compose.runtime.staticCompositionLocalOf
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

interface AppClock {
    fun wallMillis(): Long

    fun elapsedRealtimeMillis(): Long

    fun nanoTime(): Long
}

object SystemAppClock : AppClock {
    override fun wallMillis(): Long = System.currentTimeMillis()

    override fun elapsedRealtimeMillis(): Long = SystemClock.elapsedRealtime()

    override fun nanoTime(): Long = System.nanoTime()
}

val LocalAppClock = staticCompositionLocalOf<AppClock> { SystemAppClock }

@Module
@InstallIn(SingletonComponent::class)
object AppClockModule {
    @Provides
    fun provideAppClock(): AppClock = SystemAppClock
}
