package com.poyka.ripdpi.activities

import com.poyka.ripdpi.ui.screens.status.MainViewModel
import dagger.BindsOptionalOf
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

interface AutomationHostCommandInterceptor {
    fun interceptHostCommand(
        command: Any,
        viewModel: MainViewModel,
    ): Boolean
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AutomationHostCommandInterceptorOptionalBindingsModule {
    @BindsOptionalOf
    abstract fun bindAutomationHostCommandInterceptor(): AutomationHostCommandInterceptor
}
