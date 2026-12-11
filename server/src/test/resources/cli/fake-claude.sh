#!/usr/bin/env bash
{
  pwd -P
  printf '%s\n' "${ILGAEMI_TASK:-}"
  printf '%s\n' "$@"
} > "$FAKE_CLAUDE_RECORD"
env | sed -n 's/^\(GIT_[A-Z0-9_]*\)=.*/\1/p' > "$FAKE_CLAUDE_RECORD.git-variables"
printf '%s\n' "$PATH" > "$FAKE_CLAUDE_RECORD.path"
command -v ilgaemi > "$FAKE_CLAUDE_RECORD.ilgaemi" || true
ilgaemi help > "$FAKE_CLAUDE_RECORD.ilgaemi-help" 2>&1 || true
