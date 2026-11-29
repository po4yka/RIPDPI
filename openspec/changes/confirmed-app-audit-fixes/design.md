## Context

The audit uses source revision `0e231daa6b`. The release, device, and hosted gates record observed behavior after the source fixes.

## Decisions

- Use the JVM ABI at initialization and preserve existing Java method signatures.
- Use explicit import admission, one diagnostic redaction policy, and owned reset targets.
- Keep native and subprocess cleanup under the existing owner until completion.
- Use kernel peer credentials before dispatch. Transfer a protected route descriptor to the helper under private protocol v5. Preserve the raw send circuit breaker before socket work.
- Enter the app UID before the managed backend reads profile files. Use a pinned directory for helper-owned PID file checks and cleanup.
- Keep each implemented correction in a separate commit.

## Ownership

- Privacy lane owns support settings, URI admission, diagnostics share, and data reset.
- Lifecycle lane owns bridge stop, helper readiness, subprocess cleanup, and VPN start reservations.
- JNI lane owns native initialization, validation failure propagation, and related regression coverage.
- Primary lane owns callback retention, local and privileged socket policy, OpenSpec, and integration. Any changes to the private helper protocol use this lane only.

## Verification

Run owning tests, independent focused reviews, a release mapping check, and combined source gates. Confirm Android socket and lifecycle behavior on a supported device or in hosted instrumentation when available.
