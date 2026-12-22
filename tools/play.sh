#!/bin/bash
# Emulator: build, install over, tap Play and wait for the game's menu.
cd "$(dirname "$0")/.."; . tools/ui.sh; export JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-21.0.6.7-hotspot"
./gradlew -q assembleDebug -Pabi=x86_64 2>&1 | grep -vE "^w:|^$|^Note" | head -20
$A install -r app/build/outputs/apk/debug/app-debug.apk | tail -1; $A logcat -c; $A shell am start -n $P/.MainActivity >/dev/null; sleep 4; tap GRAJ
for i in $(seq 60); do sleep 1; $A logcat -d -s SlashGame | grep -q "Sound engine started" && break; done; echo "menu after $i s"; sleep 8
