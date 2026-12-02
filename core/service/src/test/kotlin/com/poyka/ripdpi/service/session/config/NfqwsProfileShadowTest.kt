package com.poyka.ripdpi.service.session.config

import com.poyka.ripdpi.utility.shellSplit
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NfqwsProfileShadowTest {
    private fun nfqwsProfileShadow(command: String) = nfqwsProfileShadow(shellSplit(command))

    @Test
    fun warnsAboutTheFirstUniversalProfileAndAllLaterProfiles() {
        val specific = "--hostlist-domains=^example.test"
        val universal = "--payload=tls_client_hello --out-range=n1-n2 --lua-desync=multisplit"
        val other = "--ipset-ip=192.0.2.0/24"
        assertEquals(
            NfqwsProfileShadow(2, 4),
            nfqwsProfileShadow("nfqws2 $specific --new $universal --new $other --new --name='last group'"),
        )
        assertNull(nfqwsProfileShadow("nfqws2 $specific --new $other --new $universal"))
        assertNull(nfqwsProfileShadow("nfqws2 $universal"))
    }

    @Test
    fun boundsAnalysisOfImportedCommands() =
        runTest {
            val limit = "nfqws2" + " --new".repeat(256)
            assertEquals(257, profileReachabilityWarning(limit)?.affectedGroups?.last())
            assertNull(profileReachabilityWarning("$limit --new"))
            assertNull(profileReachabilityWarning("nfqws2 --new --name=" + "a".repeat(256 * 1024)))
        }

    @Test
    fun numbersOnlyRunnableProfilesAndResolvesNamedTemplates() {
        val template = "--template='Web traffic' --filter-l7=http"
        val skipped = "--new --skip --lua-desync=multisplit"
        val start = "nfqws2 $template $skipped --new=first --import='Web traffic'"
        assertNull(nfqwsProfileShadow("$start --new --filter-udp=443"))
        assertEquals(NfqwsProfileShadow(2, 3), nfqwsProfileShadow("$start --new --comment='--new' --new"))
        assertEquals(NfqwsProfileShadow(1, 2), nfqwsProfileShadow("nfqws2 --template=open --new --import=open --new"))
        assertNull(nfqwsProfileShadow("nfqws2 --new --skip"))
    }

    @Test
    fun filtersAreDistinctFromNeutralOptionsAndUnknownCommands() {
        for (filter in listOf(
            "--filter-mark=0x1",
            "--filter-tcp=*",
            "--ipset-exclude-ip=::1",
            "--hostlist-exclude-domains=example.test",
        )) {
            assertNull(nfqwsProfileShadow("nfqws2 $filter --new"))
        }
        assertEquals(NfqwsProfileShadow(1, 2), nfqwsProfileShadow("nfqws2 --hostlist-auto-fail-time=60 --new"))
        for (cmd in listOf(
            "ripdpi --new",
            "nfqws2 --unknown --new",
            "nfqws2 --name --new",
            "nfqws2 --import=missing --new",
        )) {
            assertNull(cmd, nfqwsProfileShadow(cmd))
        }
    }
}
