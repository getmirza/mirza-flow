#!/usr/bin/env bash
cd /home/mahdi/rjobs/kb-one-package/fullkeyboard
export ANDROID_HOME=/opt/android-sdk
./gradlew --no-daemon --max-workers=4 -q :mirza:testDebugUnitTest --rerun --tests 'app.getmirza.keyboard.full.bench.SwipeParityExportTest' > ../exp.log 2>&1
echo "exp_exit=$?" >> ../exp.log
