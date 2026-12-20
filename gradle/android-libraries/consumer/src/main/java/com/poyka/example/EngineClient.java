package com.poyka.example;

import com.poyka.ripdpi.core.RipDpiProxyFactory;
import com.poyka.ripdpi.core.RipDpiProxyRuntime;

public final class EngineClient {
    public RipDpiProxyRuntime create(RipDpiProxyFactory factory) {
        return factory.create();
    }
}
