#!/bin/bash
# Builds and tests the debug app for the emulator; fails when anything does
cd "$(dirname "$0")/.."
bash build/wt/g.sh testDebugUnitTest assembleDebug > build/g.log 2>&1; r=$?
grep -E "^e:|error:|FAILED|AssertionError" build/g.log | head -20
grep -ho '<testsuite [^>]*errors="[0-9]*"' app/build/test-results/testDebugUnitTest/*.xml | sed 's/.*launcher\.//'
exit $r
