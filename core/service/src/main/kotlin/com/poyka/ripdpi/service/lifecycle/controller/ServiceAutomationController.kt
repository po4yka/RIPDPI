package com.poyka.ripdpi.service.lifecycle.controller

import com.poyka.ripdpi.data.status.Mode
import dagger.BindsOptionalOf
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

interface ServiceAutomationController {
    fun interceptStart(mode: Mode): Boolean = false

    fun interceptStop(currentMode: Mode): Boolean = false
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ServiceAutomationControllerOptionalBindingsModule {
    @BindsOptionalOf
    abstract fun bindServiceAutomationController(): ServiceAutomationController
}
