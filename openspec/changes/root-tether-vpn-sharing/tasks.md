# VPN-1796382217877379: Share the VPN tunnel with tethered clients in root mode

## Objective

Route tethered clients through the active VPN tunnel in root mode, fail-closed, with exact cleanup.

## Ownership

`ripdpi-root-helper-protocol`, `ripdpi-root-helper`, `ripdpi-tunnel-core` UID policy and its JNI arming adapter, the `:core:engine` root-helper client, the `:core:service` VPN session lifecycle, `:core:data` settings, and the `:app` settings UI. Single-writer lanes: `app_settings.proto`, root-helper `wire.rs` and `commands.rs`, all locale resource sets with `config/i18n/translatable-keys.txt`, and Roborazzi baselines. The first step gates the others: a failed spike stops the change.

## Execution

- [ ] VPN-1796382325301525 Confirm on a rooted device that manual rules route a hotspot client through the tunnel and record rule priorities, offload behavior, and the tethering change signal #research @item:VPN-1796382217877379
- [ ] VPN-1796382326334410 Add root-helper commands that enable, disable, and report tether sharing with owned rules, fail-closed drop, DNS redirect, IPv6 block, and stale recovery, with protocol and handler tests #feature @item:VPN-1796382217877379
- [ ] VPN-1796382327366493 Admit unattributed tunnel flows only from tethering prefixes excluding device addresses, with UID policy tests #feature @item:VPN-1796382217877379
- [ ] VPN-1796382328445308 Drive sharing from the VPN session lifecycle with reconcile on tethering, tunnel, setting, and root changes and isolated failure state, with service tests #feature @item:VPN-1796382217877379
- [ ] VPN-1796382329328348 Add the sharing setting, backup codec field, settings toggle, and status in all locales, with UI and locale gates #feature @item:VPN-1796382217877379
- [ ] VPN-1796382330312128 Run the physical rooted-device acceptance for every requirement and record evidence #feature @item:VPN-1796382217877379

## Verification

`cargo test -p ripdpi-root-helper-protocol -p ripdpi-root-helper -p ripdpi-tunnel-core --locked`, `./gradlew :core:service:testDebugUnitTest :app:testGithubDebugUnitTest`, `./gradlew :app:lintGithubDebug :core:service:lintDebug`, `./gradlew staticAnalysis`, `just ci-gates`, a `pr-reviewer` pass with `unsafe-code-auditor` and `jni-bridge-verifier` where the diff matches, and the physical rooted-device acceptance run.
