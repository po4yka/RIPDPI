# ripdpi-android-fetch-adapter

`ripdpi-android-fetch-adapter` marshals the owned-TLS fetch and native ECH requests between Java strings and `ripdpi-owned-fetch`. A failed request returns `{"error": ...}`; a JNI failure returns `null`.

## Boundaries

- JNI string conversion belongs here. Fetch logic belongs in `ripdpi-owned-fetch`.

## Checks

Run focused checks with `cargo test -p ripdpi-android-fetch-adapter`.
