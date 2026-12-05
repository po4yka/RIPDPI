## Context

`SingBoxRouteRulesParser` reads `route.rules` and keeps only `package_name` entries as `PackageRoutingRule`. Destination routing already exists as `DestinationRoutingPolicy` with domain and IP matchers, and the managed domain bypass list compiles user domains into a direct rule with the highest priority.

## Goals / Non-Goals

- Goal: apply the server's domestic destination rules with the existing destination routing policy.
- Non-goal: a new routing engine, a remote rule-set download at run time, or any change to UID admission.

## Decisions

- Map the bundle rules into `DestinationRoutingRule` with the direct action. Rejected: a separate bundle-only matcher, because it duplicates the policy owner.
- Order: user bypass rules, per-app rules, bundle destination rules, then the default tunnel action. User intent always wins.
- Accept only a rule set that the bundle embeds or pins by digest; refuse a remote reference without a digest. Rejected: fetching a rule set at connect time, because the product works offline and the server pins the dataset.
- A per-profile switch disables bundle destination rules without touching user rules.

## Risks / Trade-offs

- A large embedded rule set slows profile import -> measure parse time in the golden tests and keep matching in the native matcher.
- A direct domestic connection can fail on a filtered network -> the per-profile switch turns the rule off.

## Migration Plan

Profiles imported before the change have no bundle destination rules and behave as before. A refreshed subscription brings the rules. Rollback ignores the rules again.
