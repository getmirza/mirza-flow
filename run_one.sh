#!/usr/bin/env bash
cd /home/mahdi/rjobs/kb-one-package/fullkeyboard
export ANDROID_HOME=/opt/android-sdk
./gradlew --no-daemon --max-workers=4 :mirza:testDebugUnitTest --tests '*MirzaPacksTest' > ../one_test.log 2>&1
echo "tests_exit=$?" >> ../one_test.log
