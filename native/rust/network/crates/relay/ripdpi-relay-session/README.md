# ripdpi-relay-session

`create_session` checks the configuration schema and selects the standard
or Apps Script relay. The host supplies socket protection, runs the session,
and requests a stop. The standard relay also accepts a readiness observer.

Run `cargo test --locked -p ripdpi-relay-session` in the network workspace.
Hosts can opt in to the `snell` and `tor` features.
