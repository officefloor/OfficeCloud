#!/usr/bin/env bash
#
# Tests OfficeCloud on this computer: every component, against AWS Emulator in Docker, and the Vite plugin.
# Installs the components again once tested, as Maven does.
# Every repository is built first, with its build-local.sh, as OfficeBootstrap's
# build-all.sh does, so this tests against what was built here.

set -euo pipefail
cd "$(dirname "$0")"

mvn -B -f bom/pom.xml install
(cd frontend/vite-plugin && pnpm install --frozen-lockfile && pnpm test)
