package com.poyka.ripdpi.data.subscription.protocol

import com.poyka.ripdpi.data.profile.wireguard.AwgActivationObfuscation
import com.poyka.ripdpi.data.profile.wireguard.AwgActivationRequest
import com.poyka.ripdpi.data.subscription.AmneziaWgSubscriptionProfile
import com.poyka.ripdpi.data.subscription.WireGuardSubscriptionProfile

/**
 * Maps an [AmneziaWgSubscriptionProfile] from a sing-box bundle or WireGuard-INI
 * subscription to an [AwgActivationRequest] ready for `AwgProfileRepository.save`.
 *
 * Profile id is left blank — `AwgProfileRepository.save` mints the stable
 * `"awg-<UUID>"` id. Nullable AWG parameter fields default to 0/empty per
 * [AwgActivationObfuscation] defaults, matching the existing
 * `AwgProfileForm.toActivationRequest` mapper.
 *
 * Lives in `:core:data:runtime-state` so a subscription-imported AmneziaWG/WireGuard
 * profile is persisted through one shared mapper.
 */
fun AmneziaWgSubscriptionProfile.toActivationRequest(): AwgActivationRequest =
    AwgActivationRequest(
        profileId = "",
        privateKey = interfacePrivateKey,
        peerPublicKey = peerPublicKey,
        presharedKey = peerPresharedKey.orEmpty(),
        endpointHost = server,
        endpointPort = serverPort,
        interfaceAddressV4 = interfaceAddress.firstOrNull { ':' !in it }.orEmpty(),
        interfaceAddressV6 = interfaceAddress.firstOrNull { ':' in it }.orEmpty(),
        dnsServers = dns,
        allowedIps = if (allowedIpsSpecified) allowedIps else listOf("0.0.0.0/0"),
        mtu = mtu ?: AwgActivationRequest.DEFAULT_MTU,
        persistentKeepalive = persistentKeepalive ?: 0,
        persistentKeepaliveMax = persistentKeepaliveMax ?: 0,
        obfuscation =
            AwgActivationObfuscation(
                wireProfile = awg.wireProfile,
                jc = awg.jc ?: 0,
                jmin = awg.jmin ?: 0,
                jmax = awg.jmax ?: 0,
                s1 = awg.s1 ?: 0,
                s2 = awg.s2 ?: 0,
                s3 = awg.s3 ?: 0,
                s4 = awg.s4 ?: 0,
                h1 = awg.h1 ?: "1",
                h2 = awg.h2 ?: "2",
                h3 = awg.h3 ?: "3",
                h4 = awg.h4 ?: "4",
                i1 = awg.i1.orEmpty(),
                i2 = awg.i2.orEmpty(),
                i3 = awg.i3.orEmpty(),
                i4 = awg.i4.orEmpty(),
                i5 = awg.i5.orEmpty(),
                v3 = awg.v3,
            ),
    )

/**
 * Maps a vanilla [WireGuardSubscriptionProfile] to an [AwgActivationRequest].
 *
 * A plain WireGuard node is an AmneziaWG profile with ZERO obfuscation, so this
 * mirrors [AmneziaWgSubscriptionProfile.toActivationRequest] field-for-field but
 * with a default [AwgActivationObfuscation] (all knobs `0`/empty) — the native
 * AmneziaWG runtime degrades to plain WireGuard-over-UDP when every junk knob is
 * zeroed. Profile id is left blank for `AwgProfileRepository.save` to mint.
 */
fun WireGuardSubscriptionProfile.toActivationRequest(): AwgActivationRequest =
    AwgActivationRequest(
        profileId = "",
        privateKey = interfacePrivateKey,
        peerPublicKey = peerPublicKey,
        presharedKey = peerPresharedKey.orEmpty(),
        endpointHost = server,
        endpointPort = serverPort,
        interfaceAddressV4 = interfaceAddress.firstOrNull { ':' !in it }.orEmpty(),
        interfaceAddressV6 = interfaceAddress.firstOrNull { ':' in it }.orEmpty(),
        dnsServers = dns,
        allowedIps = if (allowedIpsSpecified) allowedIps else listOf("0.0.0.0/0"),
        mtu = mtu ?: AwgActivationRequest.DEFAULT_MTU,
        persistentKeepalive = persistentKeepalive ?: 0,
        persistentKeepaliveMax = persistentKeepaliveMax ?: 0,
        obfuscation = AwgActivationObfuscation(),
    )
