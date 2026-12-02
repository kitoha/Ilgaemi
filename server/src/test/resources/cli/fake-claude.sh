#!/usr/bin/env bash
{
  pwd -P
  printf '%s\n' "${ILGAEMI_TASK:-}"
  printf '%s\n' "$@"
} > "$FAKE_CLAUDE_RECORD"
