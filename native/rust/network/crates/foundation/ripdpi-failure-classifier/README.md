# ripdpi-failure-classifier

`ripdpi-failure-classifier` classifies observed protocol fields and responses into blocking, transport, and policy-relevant failure signals.

## Dependencies

- **Upstream:** `ripdpi-packets`.
- **Downstream:** diagnostics, runtime policy, runtime adaptive logic, and proxy/runtime adapters.

## Boundaries

- Keep classification pure over extracted evidence where possible.
- Packet parsing and field extraction stay in `ripdpi-packets`; active probing stays in diagnostics crates.

## Design notes

`block_detection/block_message.rs` finds an explicit third-party block message in a response body. `response_fingerprint` and `http_classification` both use it.

- Only an explicit message counts as a blockpage when no CSV fingerprint matches. Generic words such as "blocked", "forbidden", or "access denied" also occur on origin authorization, WAF, and error pages, so they are not evidence. The match ignores case.
- A body larger than 8 KiB is not checked: a large page of a legitimate site can quote a block message in its normal content.
- A sentence match needs a site subject ("site", "page", "resource", and similar words) followed by a block verb, for example "the requested resource is blocked". Russian uses word stems and needs no linking verb, because Russian has no copula ("Доступ к ресурсу ограничен").
- English needs a linking verb, so a label such as "This page: blocked." is not a sentence.

## Checks

Run focused checks with `cargo test -p ripdpi-failure-classifier`.
