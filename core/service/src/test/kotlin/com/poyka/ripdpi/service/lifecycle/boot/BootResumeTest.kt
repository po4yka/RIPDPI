package com.poyka.ripdpi.service.lifecycle.boot

import android.content.Intent
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.runtime.BootSessionPointer
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartRejectionReason
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BootResumeTest {
    private val vpnPointer = BootSessionPointer(profileId = "default", mode = Mode.VPN)

    @Test
    fun `skips when no session pointer was recorded`() {
        val decision =
            decideBootResume(
                action = Intent.ACTION_BOOT_COMPLETED,
                pointer = null,
                profileResumable = true,
                wasRunningAtUpdate = true,
            )
        assertTrue(decision is BootResumeDecision.Skip)
    }

    @Test
    fun `skips when the recorded profile is no longer resumable`() {
        val decision =
            decideBootResume(
                Intent.ACTION_BOOT_COMPLETED,
                pointer = vpnPointer,
                profileResumable = false,
                wasRunningAtUpdate = true,
            )
        assertTrue(decision is BootResumeDecision.Skip)
    }

    @Test
    fun `boot completed resumes the recorded mode`() {
        val decision =
            decideBootResume(
                action = Intent.ACTION_BOOT_COMPLETED,
                pointer = vpnPointer,
                profileResumable = true,
                wasRunningAtUpdate = false,
            )
        assertEquals(BootResumeDecision.Resume(Mode.VPN), decision)
    }

    @Test
    fun `locked boot completed is skipped until credential storage is available`() {
        val proxyPointer = BootSessionPointer(profileId = "p", mode = Mode.Proxy)
        val decision =
            decideBootResume(
                action = Intent.ACTION_LOCKED_BOOT_COMPLETED,
                pointer = proxyPointer,
                profileResumable = true,
                wasRunningAtUpdate = false,
            )
        assertTrue(decision is BootResumeDecision.Skip)
    }

    @Test
    fun `package replaced resumes only when the session was running at update`() {
        val decision =
            decideBootResume(
                action = Intent.ACTION_MY_PACKAGE_REPLACED,
                pointer = vpnPointer,
                profileResumable = true,
                wasRunningAtUpdate = true,
            )
        assertEquals(BootResumeDecision.Resume(Mode.VPN), decision)
    }

    @Test
    fun `package replaced is skipped when the session was not running at update`() {
        val decision =
            decideBootResume(
                action = Intent.ACTION_MY_PACKAGE_REPLACED,
                pointer = vpnPointer,
                profileResumable = true,
                wasRunningAtUpdate = false,
            )
        assertTrue(decision is BootResumeDecision.Skip)
    }

    @Test
    fun `unhandled action is skipped`() {
        val decision =
            decideBootResume(
                action = "android.intent.action.SCREEN_ON",
                pointer = vpnPointer,
                profileResumable = true,
                wasRunningAtUpdate = true,
            )
        assertTrue(decision is BootResumeDecision.Skip)
    }

    @Test
    fun `reconnecting is published on an accepted start from a halted store`() {
        assertEquals(
            Mode.VPN,
            reconnectingResumeMode(
                ServiceStartResult.Accepted(
                    com.poyka.ripdpi.data
                        .testPauseAuthority()
                        .reserveStart(Mode.VPN),
                ),
                AppStatus.Halted,
            ),
        )
        assertEquals(
            Mode.Proxy,
            reconnectingResumeMode(
                ServiceStartResult.Accepted(
                    com.poyka.ripdpi.data
                        .testPauseAuthority()
                        .reserveStart(Mode.Proxy),
                ),
                AppStatus.Halted,
            ),
        )
    }

    @Test
    fun `a rejected start never publishes reconnecting - no stuck state`() {
        assertNull(
            reconnectingResumeMode(
                ServiceStartResult.Rejected(Mode.VPN, ServiceStartRejectionReason.VpnConsentMissing),
                AppStatus.Halted,
            ),
        )
    }

    @Test
    fun `an already-active store is not demoted to reconnecting`() {
        // e.g. an automation-intercepted Accepted that dispatched no foreground service,
        // or a resume racing a still-running session.
        assertNull(
            reconnectingResumeMode(
                ServiceStartResult.Accepted(
                    com.poyka.ripdpi.data
                        .testPauseAuthority()
                        .reserveStart(Mode.VPN),
                ),
                AppStatus.Running,
            ),
        )
        assertNull(
            reconnectingResumeMode(
                ServiceStartResult.Accepted(
                    com.poyka.ripdpi.data
                        .testPauseAuthority()
                        .reserveStart(Mode.VPN),
                ),
                AppStatus.Reconnecting,
            ),
        )
    }

    @Test
    fun `default profile id is always resumable`() =
        runTest {
            val guard = DefaultBootResumeProfileGuard(FakeProxyGroupRepository(groups = emptyList())) {}
            assertTrue(guard.isResumable("default"))
            assertTrue(guard.isResumable(""))
        }

    @Test
    fun `non-default profile is not resumable when no proxy groups remain`() =
        runTest {
            val guard = DefaultBootResumeProfileGuard(FakeProxyGroupRepository(groups = emptyList())) {}
            assertFalse(guard.isResumable("some-subscription-profile"))
        }

    @Test
    fun `non-default profile is resumable while at least one proxy group exists`() =
        runTest {
            val guard =
                DefaultBootResumeProfileGuard(
                    FakeProxyGroupRepository(
                        groups =
                            listOf(
                                ProxyGroup(
                                    id = "g1",
                                    name = "Group",
                                    type = ProxyGroupType.SUBSCRIPTION,
                                    order = 0,
                                    isSelector = false,
                                ),
                            ),
                    ),
                    recoverPendingProfileMutations = {},
                )
            assertTrue(guard.isResumable("some-subscription-profile"))
        }

    @Test
    fun `non-default profile recovery completes before profile validation`() =
        runTest {
            val calls = mutableListOf<String>()
            val repository = FakeProxyGroupRepository(emptyList()) { calls += "list" }
            val guard = DefaultBootResumeProfileGuard(repository) { calls += "recover" }

            guard.isResumable("subscription")

            assertEquals(listOf("recover", "list"), calls)
        }

    @Test
    fun `recovery cancellation does not validate stale profile state`() =
        runTest {
            var listed = false
            val repository = FakeProxyGroupRepository(emptyList()) { listed = true }
            val guard =
                DefaultBootResumeProfileGuard(repository) {
                    throw CancellationException("recovery cancelled")
                }

            val failure = runCatching { guard.isResumable("subscription") }.exceptionOrNull()

            assertTrue(failure is CancellationException)
            assertFalse(listed)
        }

    private class FakeProxyGroupRepository(
        private val groups: List<ProxyGroup>,
        private val onList: () -> Unit = {},
    ) : ProxyGroupRepository {
        override suspend fun add(group: ProxyGroup) = Unit

        override suspend fun update(group: ProxyGroup) = Unit

        override suspend fun compensateReplacement(groups: List<ProxyGroup>) {
            replaceAll(
                com.poyka.ripdpi.data
                    .testPauseAuthority()
                    .reserveStop(),
                groups,
            )
        }

        override suspend fun delete(
            preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
            id: String,
        ) = Unit

        override suspend fun replaceAll(
            receipt: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
            groups: List<ProxyGroup>,
        ) = Unit

        override suspend fun list(): List<ProxyGroup> {
            onList()
            return groups
        }

        override fun groups(): Flow<List<ProxyGroup>> = flowOf(groups)
    }
}
