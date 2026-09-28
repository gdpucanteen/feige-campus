#!/usr/bin/env bash
set -euo pipefail

printf '%s\n' \
  'This V1 security gate is retired and does not validate V2.' \
  'Use .github/workflows/ci-v2.yml for V2 validation.' \
  'Before release, follow docs/operations/V2-RELEASE-CHECKLIST.md.'
exit 2
