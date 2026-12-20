#!/usr/bin/env bash
set -euo pipefail

source_root="$(cd "$(dirname "${BASH_SOURCE[0]}")"/../.. && pwd)"
tmp_dir="$(mktemp -d "${TMPDIR:-/tmp}/ripdpi-mutants-wrapper-test.XXXXXX")"
trap 'rm -rf "$tmp_dir"' EXIT

bin_dir="$tmp_dir/bin"
log_path="$tmp_dir/cargo.log"
repo_root="$(cd "$tmp_dir" && pwd)/app"
err_path="$tmp_dir/stderr.log"
mkdir -p "$bin_dir"

cat >"$bin_dir/cargo" <<'STUB'
#!/usr/bin/env bash
set -euo pipefail

case "${1:-}" in
  metadata)
    printf '{"packages":[{"name":"ripdpi-desync"},{"name":"ripdpi-packets"}]}\n'
    ;;
  mutants)
    for ((i=1;i<=$#;i++)); do
      if [ "${!i}" = "--in-diff" ]; then
        j=$((i+1))
        cat "${!j}" >>"$CARGO_STUB_LOG"
      fi
    done
    printf 'RIPDPI_REPO_ROOT=%q\n' "${RIPDPI_REPO_ROOT:-}" >>"$CARGO_STUB_LOG"
    printf 'RIPDPI_CONTRACT_FIXTURES_DIR=%q\n' "${RIPDPI_CONTRACT_FIXTURES_DIR:-}" >>"$CARGO_STUB_LOG"
    printf '%q ' "$@" >>"$CARGO_STUB_LOG"
    printf '\n' >>"$CARGO_STUB_LOG"
    ;;
  *)
    echo "unexpected cargo command: ${1:-}" >&2
    exit 9
    ;;
esac
STUB
chmod +x "$bin_dir/cargo"

network="$repo_root/native/rust/network"
mkdir -p "$repo_root/scripts/ci" "$network/crates" "$repo_root/native/rust/crates"
cp "$source_root/scripts/ci/run-rust-mutants.sh" "$repo_root/scripts/ci/"
(
  unset GIT_DIR GIT_INDEX_FILE GIT_WORK_TREE
  export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1
  export GIT_AUTHOR_NAME=Test GIT_AUTHOR_EMAIL=test@example.org
  export GIT_COMMITTER_NAME=Test GIT_COMMITTER_EMAIL=test@example.org
  git init -q "$repo_root"
  git init -q "$network"
  for version in 1 2; do
    echo "pub const N: usize = $version;" >"$network/crates/network.rs"
    echo "pub const V: usize = $version;" >"$repo_root/native/rust/crates/app.rs"
    git -C "$network" add .
    git -C "$network" commit -qm update
    git -C "$repo_root" add native/rust/crates
    git -C "$repo_root" update-index --add --cacheinfo "160000,$(git -C "$network" rev-parse HEAD),native/rust/network"
    git -C "$repo_root" commit -qm update
  done
  git -C "$repo_root" update-ref refs/remotes/origin/main HEAD~1
)

run_wrapper() {
  env -u GIT_DIR -u GIT_INDEX_FILE -u GIT_WORK_TREE PATH="$bin_dir:$PATH" CARGO_STUB_LOG="$log_path" bash "$repo_root/scripts/ci/run-rust-mutants.sh" "$@"
}

assert_log_contains() {
  local expected="$1"
  if ! grep -Fq -- "$expected" "$log_path"; then
    echo "expected cargo log to contain: $expected" >&2
    echo "actual cargo log:" >&2
    cat "$log_path" >&2
    exit 1
  fi
}

assert_log_not_contains() {
  local unexpected="$1"
  if grep -Fq -- "$unexpected" "$log_path"; then
    echo "expected cargo log not to contain: $unexpected" >&2
    echo "actual cargo log:" >&2
    cat "$log_path" >&2
    exit 1
  fi
}

: >"$log_path"
missing_parent_output="$tmp_dir/missing-parent/mutants-output"
MUTANTS_OUTPUT_DIR="$missing_parent_output" run_wrapper --in-diff "git diff origin/main...HEAD"
test -d "$(dirname "$missing_parent_output")"
assert_log_contains "mutants --manifest-path"
assert_log_contains "--test-tool nextest"
assert_log_contains "--output"
assert_log_contains "--output $missing_parent_output"
assert_log_contains "mutants --manifest-path $repo_root/native/rust/network/Cargo.toml"
assert_log_contains "--output $missing_parent_output/network"
assert_log_contains "+++ b/crates/network.rs"
assert_log_contains "+pub const N: usize = 2;"
assert_log_contains "--in-diff"
assert_log_not_contains "git\\ diff\\ origin/main...HEAD"
assert_log_contains "+++ b/crates/app.rs"
assert_log_contains "+pub const V: usize = 2;"
assert_log_contains "RIPDPI_REPO_ROOT=$repo_root"
assert_log_contains "RIPDPI_CONTRACT_FIXTURES_DIR=$repo_root/contract-fixtures"
assert_log_not_contains "--jobs"

: >"$log_path"
run_wrapper --in-diff "git diff HEAD...HEAD"
assert_log_not_contains "+++ b/"

: >"$log_path"
MUTANTS_PACKAGES="ripdpi-desync missing-package" MUTANTS_JOBS=4 run_wrapper
assert_log_contains "--jobs 4"
assert_log_contains "--package ripdpi-desync"
assert_log_not_contains "--package missing-package"

: >"$log_path"
MUTANTS_SHARD_COUNT=2 MUTANTS_SHARD_INDEX=0 run_wrapper
assert_log_contains "--package"

: >"$log_path"
if MUTANTS_SHARD_COUNT=2 MUTANTS_SHARD_INDEX=2 run_wrapper 2>"$err_path"; then
  echo "expected out-of-range MUTANTS_SHARD_INDEX to fail" >&2
  exit 1
fi
grep -Fq "MUTANTS_SHARD_INDEX must be an integer in 0..1" "$err_path"
if [ -s "$log_path" ]; then
  echo "expected invalid MUTANTS_SHARD_INDEX to fail before invoking cargo" >&2
  cat "$log_path" >&2
  exit 1
fi

: >"$log_path"
if MUTANTS_JOBS=auto run_wrapper 2>"$err_path"; then
  echo "expected non-numeric MUTANTS_JOBS to fail" >&2
  exit 1
fi
grep -Fq "MUTANTS_JOBS must be a numeric cargo-mutants --jobs value" "$err_path"
if [ -s "$log_path" ]; then
  echo "expected invalid MUTANTS_JOBS to fail before invoking cargo" >&2
  cat "$log_path" >&2
  exit 1
fi

echo "run-rust-mutants wrapper self-test passed."
