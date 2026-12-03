#!/usr/bin/env bash
touch "$SMUDGE_STARTED"
for _ in $(seq 200); do
  [ -e "$SMUDGE_RELEASE" ] && break
  sleep 0.1
done
cat
