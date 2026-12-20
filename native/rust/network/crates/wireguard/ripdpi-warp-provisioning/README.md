# ripdpi-warp-provisioning

The host passes a request and a socket protector to `execute` on a Tokio
runtime. Protection runs before the direct or proxy connection. A protection
error stops the request. The host owns the JNI or other platform binding.

A timeout closes the local exchange. The remote service can already have
accepted the request. Check registration state before a retry.

Run `cargo test --locked -p ripdpi-warp-provisioning` in the network workspace.
