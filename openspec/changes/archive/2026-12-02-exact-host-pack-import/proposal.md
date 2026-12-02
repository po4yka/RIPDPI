# Keep exact host names in curated packs

Task ID: `DAT-1796190394782303`

## Why

The pack import removes the scope of exact names and lets profiles select additional subdomains.

## What Changes

Keep the source scope in the existing host rule syntax for bundled and downloaded packs.

## Capabilities

### New Capabilities

- `host-pack-domain-scope` preserves domain scope through import and application.

### Modified Capabilities

None.

## Impact

Catalog generation, Android catalog conversion, pack application and the host-pack guide.
