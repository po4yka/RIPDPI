# tor-dirmgr vendor notes

This directory is the published `tor-dirmgr` 0.49.0 crate, from
`https://static.crates.io/crates/tor-dirmgr/tor-dirmgr-0.49.0.crate`.
The archive SHA-256 is
`ceed9e6665621160a7065f3bb56f7bbc77b85aff362f0950415dd882e8c22af9`.
Its source revision is `1feb307b60d84e6e87d5477728d2465b785e2f42`.

The only local patch is the bootstrap patch. It waits for a timely directory or a returned updater schedule
when a previous bootstrap waiter was cancelled. A missing schedule must not
report success while the directory updater is still bootstrapping. The wrapper
regression is `ripdpi-tor/tests/bootstrap_retry.rs`.

The former `rusqlite` range patch is dropped. Upstream 0.49.0 allows `rusqlite` `<0.43.0`, which includes 0.41 and its bundled SQLite fix for RUSTSEC-2026-0459.
