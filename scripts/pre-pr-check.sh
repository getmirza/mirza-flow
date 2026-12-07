#!/usr/bin/env bash
# Runs on uln, before a pull request is marked ready: the same checks as the "Unit tests" workflow
# (.github/workflows/unit-tests.yml). A red run on Blacksmith costs minutes and sends the owner an e-mail, so the
# pull request stays a draft until this script passes. Own Gradle daemons only: never a bare `gradlew --stop`.
set -euo pipefail
cd "$(dirname "$0")/.."
export ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
REG="-Dorg.gradle.daemon.registry.base=/tmp/pre-pr-gradle-daemons"
trap './gradlew '"$REG"' --stop >/dev/null 2>&1 || true' EXIT
./gradlew $REG :dictation:testDebugUnitTest :app:testDebugUnitTest :keyboard:testDebugUnitTest
fullkeyboard/scripts/spec_tests_check.sh
python3 -B -m unittest discover -s fullkeyboard/scripts/speed
(cd fullkeyboard && ./gradlew $REG :mirza:testDebugUnitTest :ime:remote:testDebugUnitTest :ime:fileprovider:testDebugUnitTest)
echo "All checks that CI runs have passed; the pull request may be marked ready."
