package com.poyka.ripdpi.core.runtime.probe

import com.poyka.ripdpi.core.StrategyEngineBindings
import com.poyka.ripdpi.core.StrategyEngineNativeBindings
import com.poyka.ripdpi.core.StrategyProbeResultDto
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class ProcessGlobalStrategyEngineBindings(
    private val delegate: StrategyEngineBindings = StrategyEngineNativeBindings(),
) : StrategyEngineBindings {
    override fun luaLoadScript(
        baseDir: String,
        path: String,
    ): String? =
        withProcessGlobalLuaMutationLock {
            delegate.luaLoadScript(baseDir, path)
        }

    override fun luaReloadConfig(): String? =
        withProcessGlobalLuaMutationLock {
            delegate.luaReloadConfig()
        }

    override fun luaListStrategies(): Array<String>? = delegate.luaListStrategies()

    override fun luaLoadedScriptPaths(): Array<String>? = delegate.luaLoadedScriptPaths()

    override fun luaValidateScript(path: String): String? =
        strategyResult {
            delegate.luaValidateScript(path)
        }

    override fun validateStrategyConfigText(configText: String): String? =
        strategyResult {
            delegate.validateStrategyConfigText(configText)
        }

    override fun injectProbeResults(results: Array<StrategyProbeResultDto>): String? =
        withProcessGlobalLuaMutationLock {
            delegate.injectProbeResults(results)
        }

    private inline fun withProcessGlobalLuaMutationLock(block: () -> String?): String? =
        strategyEngineProcessGlobalMutationLock.withLock {
            strategyResult(block)
        }

    @Suppress("TooGenericExceptionCaught")
    private inline fun strategyResult(block: () -> String?): String? =
        try {
            block()
        } catch (failure: RuntimeException) {
            if (failure.javaClass != RuntimeException::class.java) throw failure
            "Native strategy operation failed"
        }
}

private val strategyEngineProcessGlobalMutationLock = ReentrantLock()
