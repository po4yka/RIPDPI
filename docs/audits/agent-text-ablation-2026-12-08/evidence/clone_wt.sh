#!/usr/bin/env bash
set -e
git clone -q --shared --no-checkout <repo> "$1"
cd "$1"; git checkout -q --detach "$2"
git remote remove origin
for b in $(git for-each-ref --format='%(refname:short)' refs/heads); do git branch -q -D "$b"; done
cp <repo>/local.properties . 2>/dev/null || true
