#!/bin/bash
# For tests on the emulator. source it, then: tap <text> | shot <name>
export MSYS_NO_PATHCONV=1; A="/d/Android/Sdk/platform-tools/adb -s ${SERIAL:-emulator-5590}"; P=pl.slashclient.launcher
tap() { local xy; $A shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; xy=$($A shell cat /sdcard/u.xml | python -c "
import re,sys
s=sys.stdin.buffer.read().decode('utf-8'); t=sys.argv[1]
for m in re.finditer(r'text=\"([^\"]*)\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',s):
    if t in m[1]: print((int(m[2])+int(m[4]))//2,(int(m[3])+int(m[5]))//2); break
" "$1"); [ -n "$xy" ] && $A shell input tap $xy || echo "no \"$1\" on screen"; }
shot() { $A exec-out screencap -p > build/$1.png; }
