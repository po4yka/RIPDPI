---
task_id: VPN-1796382217877379
change: root-tether-vpn-sharing
commit_sha: null
local: required
local_evidence: null
remote_ci: required
remote_ci_evidence: null
device: required
device_evidence: null
artifact: required
artifact_evidence: null
deployment: not_applicable
deployment_evidence: No deployment is owned by this change.
---

# Verification

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-TETHER-OPT-IN | VPN-1796382329328348 | Pending: settings and backup codec tests, edition check of the Play package. | Pending |
| REQ-TETHER-ROUTE | VPN-1796382326334410 | Pending: helper and service tests, hotspot client run on a rooted device. | Pending |
| REQ-TETHER-DNS | VPN-1796382326334410 | Pending: helper tests, upstream capture during a client lookup. | Pending |
| REQ-TETHER-NO-DIRECT | VPN-1796382326334410 | Pending: helper tests, IPv6 and tunnel-loss runs with upstream capture. | Pending |
| REQ-TETHER-CLEANUP | VPN-1796382328445308 | Pending: stale-recovery tests, rule comparison before and after disconnect and `am kill`. | Pending |
| REQ-TETHER-SPLIT-TUNNEL | VPN-1796382327366493 | Pending: UID policy tests. | Pending |
| REQ-TETHER-STATUS | VPN-1796382328445308 | Pending: service and UI tests with a failing helper. | Pending |
| REQ-TETHER-PRIVACY | VPN-1796382328445308 | Pending: log and export inspection after a sharing session. | Pending |

Step VPN-1796382325301525 gates the change, and step VPN-1796382330312128 supplies the rooted-device evidence for every row.
