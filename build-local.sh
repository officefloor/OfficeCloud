#!/usr/bin/env bash
#
# Builds OfficeCloud on this computer, installing its components into the local Maven repository, and its Vite
# plugin into the local registry.
# Runs no tests: test-local.sh does.
#
# OfficeBootstrap's build-all.sh runs this for every repository, in order,
# then each test-local.sh. So this repository decides how it is built.

set -euo pipefail
cd "$(dirname "$0")"

mvn -B -f bom/pom.xml install -DskipTests
frontend/vite-plugin/install-local.sh --skip-tests
