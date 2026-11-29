# DGN-1795868945773730

## Execution

- [x] DGN-1795869175570371 The two node-address-check contract files are vendored byte-for-byte, vendored-deploy-contracts.sha256 is updated, and the deploy contract-sync job passes #feature !high @item:DGN-1795868945773730
- [ ] DGN-1795869176041476 A diagnostics action runs a TCP connect, a TLS handshake and a bulk transfer of an exact 65536-byte body in each direction on that connection to an operator-entered address and port and records each probe result by stage, with ICMP recorded only as a hint #feature !high @item:DGN-1795868945773730
- [ ] DGN-1795869176511401 The app generates one Ed25519 key per device, keeps its seed sealed by a non-exportable Android Keystore key, shows the public key for the operator trust file, and never exports the private key #feature !high @item:DGN-1795868945773730
- [ ] DGN-1795869176997438 The app exports one attestation file that validates against the vendored schema, and a tampered record fails signature verification in a test #feature !high @item:DGN-1795868945773730
- [ ] DGN-1795869189217727 The attestation carries only the fields that the schema requires, and the action is not part of automatic diagnostics or field reports #feature !high @item:DGN-1795868945773730
