package com.poyka.ripdpi.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

class Tun2SocksDirectDnsJniContractTest {
    @Test
    fun `direct DNS native methods are static exports on outer bindings class`() {
        assertStaticNative("jniRegisterDirectDnsSocketBinderNative", Any::class.java)
        assertStaticNative("jniUnregisterDirectDnsSocketBinderNative", Long::class.javaPrimitiveType!!)
    }

    private fun assertStaticNative(
        name: String,
        parameter: Class<*>,
    ) {
        val method = Tun2SocksNativeBindings::class.java.getDeclaredMethod(name, parameter)
        assertTrue("$name must match the outer-class Rust JNI export", Modifier.isStatic(method.modifiers))
        assertTrue("$name must remain native", Modifier.isNative(method.modifiers))
    }
}

class TunDeviceQualificationJniContractTest {
    @Test
    fun `qualification probe keeps its instance JNI signature`() {
        val method =
            TunDeviceQualificationNativeBindings::class.java.getDeclaredMethod(
                "jniProbeUnprivilegedBindToDevice",
            )

        assertTrue("probe must remain native", Modifier.isNative(method.modifiers))
        assertFalse("Rust export accepts jobject, not jclass", Modifier.isStatic(method.modifiers))
        assertEquals(Int::class.javaPrimitiveType, method.returnType)
    }
}

class TunKernelIdentityJniContractTest {
    @Test
    fun `identity read and constructor keep the exact JNI descriptor`() {
        val method =
            TunKernelIdentityNativeBindings::class.java.getDeclaredMethod(
                "jniReadTunKernelIdentity",
                Int::class.javaPrimitiveType,
            )
        assertTrue(Modifier.isNative(method.modifiers))
        assertFalse(Modifier.isStatic(method.modifiers))
        assertEquals(TunKernelIdentity::class.java, method.returnType)
        val constructor =
            TunKernelIdentity::class.java.getConstructor(String::class.java, Int::class.javaPrimitiveType)
        val identity = constructor.newInstance("private-tun-name", 17)
        assertEquals("private-tun-name", identity.interfaceName)
        assertEquals(17, identity.interfaceIndex)
        assertEquals("TunKernelIdentity(redacted)", identity.toString())
    }
}
