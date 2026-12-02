## Context

The native matcher accepts an exact name with a leading caret. The catalog and profile already store string lists or text.

## Goals / Non-Goals

Use the existing notation at both import boundaries. Keep ordinary entries in older catalogs readable.

## Decisions

Encode a full name as a caret followed by the normalized hostname. Keep a plain or root name as a subtree. Combine duplicate source rules by union in source order. Preserve an existing manual rule when merging the same name. Validate the raw source value before applying the marker.

## Risks / Trade-offs

Old catalogs contain no information about discarded scope. A new import can restore it. Edited profile text must stay under the user's control.

## Migration Plan

Regenerate the bundled catalog from its sources. A new verified refresh replaces a downloaded snapshot.
