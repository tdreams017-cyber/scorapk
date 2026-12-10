#!/usr/bin/env bash
set -euo pipefail
./gradlew buildOrbitApks
ls -lh release/
