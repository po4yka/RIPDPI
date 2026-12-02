package com.poyka.ripdpi.core.runtime.probe

import androidx.annotation.Keep
import com.poyka.ripdpi.core.RipDpiNativeLoader

@Keep
object StrategyCompatibilityNativeBindings {
    fun inspect(
        text: String,
        mode: String,
    ): String? {
        RipDpiNativeLoader.ensureLoaded()
        return jniInspect(text, mode)
    }

    private external fun jniInspect(
        text: String,
        mode: String,
    ): String?
}
