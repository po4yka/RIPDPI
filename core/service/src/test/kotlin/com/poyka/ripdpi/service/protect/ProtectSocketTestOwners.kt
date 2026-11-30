package com.poyka.ripdpi.service.protect

internal fun testActiveProtectSocketPathProvider(): ActiveProtectSocketPathProvider =
    ActiveProtectSocketPathProvider().apply { set("/test-owned-protect") { true } }
