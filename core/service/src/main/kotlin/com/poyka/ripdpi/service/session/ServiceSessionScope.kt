package com.poyka.ripdpi.service.session

import dagger.BindsInstance
import dagger.hilt.DefineComponent
import dagger.hilt.components.SingletonComponent
import javax.inject.Scope
import kotlin.annotation.AnnotationRetention.RUNTIME

@Scope
@Retention(RUNTIME)
internal annotation class ServiceSessionScope

@ServiceSessionScope
@DefineComponent(parent = SingletonComponent::class)
internal interface ProxyServiceSessionComponent

@DefineComponent.Builder
internal interface ProxyServiceSessionComponentBuilder {
    fun host(
        @BindsInstance host: ServiceCoordinatorHost,
    ): ProxyServiceSessionComponentBuilder

    fun build(): ProxyServiceSessionComponent
}

@ServiceSessionScope
@DefineComponent(parent = SingletonComponent::class)
internal interface VpnServiceSessionComponent
