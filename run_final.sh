#!/usr/bin/env bash
cd /home/mahdi/rjobs/kb-one-package/fullkeyboard
export ANDROID_HOME=/opt/android-sdk
./gradlew --no-daemon --max-workers=4 :mirza:testDebugUnitTest --continue > ../final_tests.log 2>&1
echo "tests_exit=$?" >> ../final_tests.log
./gradlew --no-daemon --max-workers=4 -q -PqualityTelemetry=true :mirza:assembleRelease > ../final_build.log 2>&1
echo "build_exit=$?" >> ../final_build.log
