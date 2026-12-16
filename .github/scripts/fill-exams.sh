#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
exec mvn -B -f data/app/pom.xml -Pfill-exams compile exec:java \
    -Dexec.args="--pages-root . --repo-root data"
