# Curated Host-Pack Presets

RIPDPI bundles three curated host-pack presets for the Advanced settings screen:

- `youtube`
- `telegram`
- `discord`

These presets are app-side convenience lists only. They rewrite the existing `hostsMode`, `hostsBlacklist`, and `hostsWhitelist` settings (the `HostPackApplyResult` fields in `HostPackCatalog.kt`) and do not add any new engine behavior.

The app ships with a bundled snapshot and can also refresh those packs manually at runtime. Runtime refresh is opt-in, uses the canonical `raw.githubusercontent.com` release artifact, and only replaces the on-device cache after SHA-256 verification succeeds.

## Source Policy

The bundled snapshot preserves offline functionality. An optional, explicit
runtime refresh may access GitHub; bundled packs are generated through:

```bash
python3 scripts/sync_host_packs.py
```

The sync script normalizes upstream domain lists into `core/service/src/main/assets/host-packs/catalog.json` and records the source URL, ref, and latest commit SHA for traceability.

## Runtime Refresh

The Advanced settings screen can fetch a newer curated snapshot from the configured upstream source.

Runtime refresh behavior:

- Retrofit downloads the published checksum first.
- RIPDPI streams `geosite.dat` to a temporary file while computing SHA-256 locally.
- The app refuses to replace the current curated packs unless the computed digest matches the published checksum exactly.
- Only safe `ROOT_DOMAIN` and `FULL` geosite rules are converted into host-list entries.
- `PLAIN` and `REGEX` rules are skipped because the pack importer accepts domain names.
- The verified result is cached in app-private storage and survives restarts.

## Normalization Rules

- Plain domain names, `domain:` entries and GeoSite `ROOT_DOMAIN` records match the name and its subdomains. The importer stores the lowercase name.
- A `full:` entry or GeoSite `FULL` record matches only the exact name. For example, `full:Login.Example.com` becomes `^login.example.com`.
- Unsupported geosite rule kinds such as `keyword:` and `regexp:` are skipped.
- Each name keeps its first position in the pack. If the pack contains both an exact rule and a subtree rule for one name, the subtree rule covers both.

## Matching and merging

Refreshing the catalog leaves the profile unchanged. Open a pack to preview its effect on the selected list. The dialog shows added and removed rules. A separate entry shows when a rule starts or stops matching subdomains. For example, replacing `^example.test` with `example.test` extends that rule to subdomains even though the list still has one entry. More specific exceptions still apply.

Switch between Merge and Replace or change the target list to update the preview. Apply saves the selected list and activates its mode. Cancel keeps both lists and the active mode.

Merging a pack keeps existing manual rules and appends rules for missing names. For example, if the list already contains `^example.com`, merging a pack that contains `domain:example.com` preserves the exact rule.

Older downloaded catalogs store full names as plain entries. Refresh the catalog to recover the original scopes. In a previously applied list, add `^` to the affected names, or use Replace to overwrite that list with the corrected pack.

In the advanced host editor, separate rules with spaces or newlines. The CLI accepts the same entries with `--hosts` and accepts addresses and networks with `--ipset`. In YAML or TOML strategy files, put each entry in `match.hosts`. Quote entries that start with `!` in YAML.

| Entry | Match |
| --- | --- |
| `example.com` | The domain and its subdomains |
| `^login.example.com` | The exact domain name |
| `!private.example.com` | Exclude the domain and its subdomains |
| `!^login.example.com` | Exclude only the exact domain name |
| `192.0.2.0/24` | Addresses in the IPv4 network |
| `!2001:db8::/32` | Exclude addresses in the IPv6 network |

The closest matching domain rule wins. A more specific name can re-enable a host within an excluded subtree. If two entries name the same domain, the first entry sets its scope and action. A list containing only domain exceptions selects no names. An excluded network always wins over an included network.

If both domain and network rules are present, both conditions must match. If a list contains only excluded networks, addresses outside those networks match.
