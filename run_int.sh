#!/usr/bin/env bash
cd /home/mahdi/rjobs/kb-one-package/fullkeyboard
export ANDROID_HOME=/opt/android-sdk
./gradlew --no-daemon --max-workers=4 :mirza:testDebugUnitTest --tests '*MirzaEmojiRemoveRecentTest' --tests '*MirzaOwner27cTest' --tests '*MirzaLostDictationTest' --tests '*MirzaEmoji*' > ../int_tests2.log 2>&1
echo "tests_exit=$?" >> ../int_tests2.log
