#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")"/../.. && pwd)"
cd "$repo_root/native/rust"
for manifest in Cargo.toml network/Cargo.toml; do
  packages=$(cargo metadata --locked --manifest-path "$manifest" --format-version 1 --no-deps |
    jq -r '.packages[] | select(.features.loom != null) | .name')
  if [[ -z "$packages" ]]; then
    echo "error: no packages in $manifest expose the loom feature" >&2
    exit 1
  fi
  args=()
  while IFS= read -r package; do
    args+=(--package "$package")
  done <<<"$packages"

  echo "==> loom in $manifest: ${args[*]}"
  cargo test --locked --manifest-path "$manifest" "${args[@]}" --features loom -- loom
done
