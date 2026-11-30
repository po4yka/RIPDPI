package com.poyka.ripdpi.service.check.nodecheck

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class NodeCheckKeysTest {
    @get:Rule val folder = TemporaryFolder()

    private fun wrapKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `the identity survives a restart and the stored blob is iv, sealed seed and tag`() {
        val file = File(folder.root, "key.bin")
        val wrap = wrapKey()
        val first = NodeCheckKeys(file, { wrap }).signer()
        val second = NodeCheckKeys(file, { wrap }).signer()

        assertArrayEquals(first.publicKey, second.publicKey)
        assertArrayEquals(first.sign("m".toByteArray()), second.sign("m".toByteArray()))
        assertEquals(12 + 32 + 16, file.length().toInt())
    }

    @Test
    fun `a lost wrapping key mints a new identity instead of failing`() {
        val file = File(folder.root, "key.bin")
        val before = NodeCheckKeys(file, { wrapKey() }).signer().publicKey
        val after = NodeCheckKeys(file, { wrapKey() }).signer().publicKey

        assertFalse(before.contentEquals(after))
        assertNotEquals(0, after.size)
    }
}
