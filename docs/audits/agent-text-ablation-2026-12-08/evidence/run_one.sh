#!/usr/bin/env bash
set -u
id=$1; sha=$2; task=$3; cond=$4
A=<scratch>/ablation
WT=/Users/Shared/ripdpi-eval/runs/$id; OUT=$A/out/$id; mkdir -p $OUT
cd <repo>
git worktree add -q --detach "$WT" "$sha" >/dev/null 2>&1 || { echo "wt fail $id" > $OUT/error; exit 1; }
cp <repo>/local.properties "$WT/" 2>/dev/null
if [ "$cond" = A ]; then (cd "$WT" && git submodule update --init -q .agents/vendor/rust-skills) >$OUT/submodule.log 2>&1; fi
cd "$WT"
start=$(date +%s)
timeout 2700 claude -p "$(cat $A/$task.prompt)" --model sonnet --setting-sources project,local --strict-mcp-config \
  --permission-mode auto --max-turns 80 --output-format stream-json --verbose > $OUT/stream.jsonl 2> $OUT/stderr.log
echo "rc=$? secs=$(( $(date +%s) - start ))" > $OUT/run.txt
git -C "$WT" log --format='%H %s' "$sha"..HEAD > $OUT/commits.txt
git -C "$WT" status --short > $OUT/status.txt
