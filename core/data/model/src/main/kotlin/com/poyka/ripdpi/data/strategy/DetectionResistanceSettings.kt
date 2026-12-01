package com.poyka.ripdpi.data.strategy

const val TlsFingerprintProfileChromeStable = "chrome_stable"
const val TlsFingerprintProfileChromeDesktopStable = "chrome_desktop_stable"
const val TlsFingerprintProfileFirefoxStable = "firefox_stable"
const val TlsFingerprintProfileFirefoxEchStable = "firefox_ech_stable"
const val TlsFingerprintProfileSafariStable = "safari_stable"
const val TlsFingerprintProfileEdgeStable = "edge_stable"

const val EntropyModeDisabled = "disabled"
const val EntropyModePopcount = "popcount"
const val EntropyModeShannon = "shannon"
const val EntropyModeCombined = "combined"

const val DefaultEntropyPaddingTargetPermil = 3400
const val DefaultEntropyPaddingMax = 256
const val DefaultShannonEntropyTargetPermil = 7920
const val DefaultEvolutionEpsilon = 0.1

// Evolver time-knob defaults mirror constants in ripdpi-runtime-strategy/src/strategy_evolver.rs
const val DefaultEvolutionExperimentTtlMs: Long = 30_000L
const val DefaultEvolutionDecayHalfLifeMs: Long = 3_600_000L
const val DefaultEvolutionCooldownAfterFailures: Int = 3
const val DefaultEvolutionCooldownMs: Long = 300_000L

fun normalizeTlsFingerprintProfile(value: String): String =
    when (value.trim().lowercase()) {
        TlsFingerprintProfileChromeStable -> TlsFingerprintProfileChromeStable
        TlsFingerprintProfileChromeDesktopStable -> TlsFingerprintProfileChromeDesktopStable
        TlsFingerprintProfileFirefoxStable -> TlsFingerprintProfileFirefoxStable
        TlsFingerprintProfileFirefoxEchStable -> TlsFingerprintProfileFirefoxEchStable
        TlsFingerprintProfileSafariStable -> TlsFingerprintProfileSafariStable
        TlsFingerprintProfileEdgeStable -> TlsFingerprintProfileEdgeStable
        "native_default" -> TlsFingerprintProfileChromeStable
        else -> TlsFingerprintProfileChromeStable
    }

/** Maps imported uTLS fingerprint aliases to supported native profile ids, or rejects unknown aliases. */
fun normalizeImportedTlsFingerprint(value: String): String? =
    when (value.trim().lowercase()) {
        "chrome", TlsFingerprintProfileChromeStable -> TlsFingerprintProfileChromeStable
        "chrome_desktop", TlsFingerprintProfileChromeDesktopStable -> TlsFingerprintProfileChromeDesktopStable
        "firefox", TlsFingerprintProfileFirefoxStable -> TlsFingerprintProfileFirefoxStable
        "firefox_ech", TlsFingerprintProfileFirefoxEchStable -> TlsFingerprintProfileFirefoxEchStable
        "safari", TlsFingerprintProfileSafariStable -> TlsFingerprintProfileSafariStable
        "edge", TlsFingerprintProfileEdgeStable -> TlsFingerprintProfileEdgeStable
        else -> null
    }

fun tlsFingerprintProfileSummary(value: String): String =
    when (normalizeTlsFingerprintProfile(value)) {
        TlsFingerprintProfileChromeStable -> "Chrome stable"
        TlsFingerprintProfileChromeDesktopStable -> "Chrome desktop stable"
        TlsFingerprintProfileFirefoxStable -> "Firefox stable"
        TlsFingerprintProfileFirefoxEchStable -> "Firefox stable (ECH)"
        TlsFingerprintProfileSafariStable -> "Safari stable"
        TlsFingerprintProfileEdgeStable -> "Edge stable"
        else -> "Chrome stable"
    }

fun normalizeEntropyMode(value: String): String =
    when (value.trim().lowercase()) {
        EntropyModePopcount -> EntropyModePopcount
        EntropyModeShannon -> EntropyModeShannon
        EntropyModeCombined -> EntropyModeCombined
        else -> EntropyModeDisabled
    }

private const val EntropyModeCombinedProto = 3

fun entropyModeFromProto(value: Int): String =
    when (value) {
        1 -> EntropyModePopcount
        2 -> EntropyModeShannon
        EntropyModeCombinedProto -> EntropyModeCombined
        else -> EntropyModeDisabled
    }

fun entropyModeToProto(value: String): Int =
    when (normalizeEntropyMode(value)) {
        EntropyModePopcount -> 1
        EntropyModeShannon -> 2
        EntropyModeCombined -> EntropyModeCombinedProto
        else -> 0
    }
