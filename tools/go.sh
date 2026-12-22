#!/bin/bash
# Build, start, wait up to N s for a text in the log, show problems, take a screenshot: tools/go.sh <serial> <seconds> <shot> <text>
cd "$(dirname "$0")/.."; ./gradlew -q assembleDebug 2>&1 | grep -v ^Note | tail -20; bash tools/run.sh $1 >/dev/null
A="/d/Android/Sdk/platform-tools/adb -s $1"
for i in $(seq $2); do sleep 1; $A logcat -d > build/log.txt; grep -qE "${4:-xxx}|Fatal signal|Game crashed" build/log.txt && break; done; sleep 3; echo "after $i s"
$A logcat -d > build/log.txt
grep -E " (SlashGame|DEBUG|AndroidRuntime|libc) *:" build/log.txt | grep -vE "s_glBind|DEBUG_STREAM|Incompatible Java|\|--|	fabric-" | cut -c32-300 | grep -E "WARN|ERROR|xception|Caused|Fatal|vulkan|Vulkan|crash|Sound|OpenAL|Backend|    #" | head -${LINES_:-50}
$A exec-out screencap -p > build/$3.png
