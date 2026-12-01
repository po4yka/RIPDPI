package com.poyka.ripdpi.service.runtime.activation

import com.poyka.ripdpi.data.profile.wireguard.AwgActivationRequest
import com.poyka.ripdpi.data.status.InitialTransportSelectionException
import com.poyka.ripdpi.service.provider.awg.ActiveAwgRuntimeRegistry
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisor
import com.poyka.ripdpi.service.provider.awg.RecordingAmneziaWgRuntimeConfigResolver
import com.poyka.ripdpi.service.provider.awg.TestRipDpiAmneziaWgFactory
import com.poyka.ripdpi.service.relay.health.RelayHealthScope
import com.poyka.ripdpi.service.relay.health.RelayProbePlan
import com.poyka.ripdpi.service.relay.health.RelayTargetCategory
import com.poyka.ripdpi.service.relay.model.AmneziaWgEgressKind
import com.poyka.ripdpi.service.relay.model.EgressRequirements
import com.poyka.ripdpi.service.relay.model.InitialRelayCandidate
import com.poyka.ripdpi.service.relay.model.InitialRelayRaceResult
import com.poyka.ripdpi.service.relay.model.InitialRelayTransportClass
import com.poyka.ripdpi.service.relay.supervisor.InitialRelayRacePlan
import com.poyka.ripdpi.service.relay.supervisor.RelayActiveProbe
import com.poyka.ripdpi.service.relay.supervisor.RelayActiveProbeResult
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AwgEgressReadinessVerifierTest {
    @Test
    fun `replaced AWG runtime cannot reuse previous egress success`() =
        runTest {
            val supervisor =
                AmneziaWgRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    amneziaWgFactory = TestRipDpiAmneziaWgFactory(),
                    runtimeConfigResolver = RecordingAmneziaWgRuntimeConfigResolver(),
                    activeRegistry = ActiveAwgRuntimeRegistry(),
                )
            var probeSucceeds = true
            val states = mutableListOf<String>()
            val selected = mutableListOf<InitialRelayRaceResult>()
            val verifier =
                AwgEgressReadinessVerifier(
                    supervisor,
                    RelayActiveProbe { _, _, _ ->
                        RelayActiveProbeResult(
                            probeSucceeds,
                            statusCode = if (probeSucceeds) 204 else 503,
                            latencyMs = 10L,
                        )
                    },
                )
            val request =
                AwgActivationRequest(
                    profileId = "awg-test",
                    privateKey = "privkey==",
                    peerPublicKey = "peerpub==",
                    endpointHost = "vpn.example.org",
                    endpointPort = 51820,
                    interfaceAddressV4 = "10.8.0.2/32",
                )
            val plan =
                InitialRelayRacePlan(
                    probePlan =
                        RelayProbePlan(
                            "https://probe.example/generate_204",
                            RelayTargetCategory.ApplicationHttp,
                            EgressRequirements(tcpConnect = true, udpAssociate = false),
                        ),
                    candidates =
                        listOf(
                            InitialRelayCandidate(
                                InitialRelayTransportClass.UdpObfuscation,
                                request.profileId,
                                AmneziaWgEgressKind,
                            ),
                        ),
                    requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                    healthScope = RelayHealthScope("network-test", 1L),
                )

            suspend fun verify() = verifier.verify(request.profileId, plan, { states += it.state }, selected::add)

            supervisor.start(request) {}
            verify()
            supervisor.stop()
            probeSucceeds = false
            supervisor.start(request) {}

            val failure = runCatching { verify() }.exceptionOrNull()

            assertTrue(failure is InitialTransportSelectionException)
            assertEquals("exhausted", states.last())
            assertEquals(1, selected.size)
            assertNull(supervisor.runtime)
        }
}
