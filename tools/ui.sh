#!/bin/bash
# For tests on the emulator. source it, then: tap <text> | shot <name>
export MSYS_NO_PATHCONV=1; A="/d/Android/Sdk/platform-tools/adb -s ${SERIAL:-emulator-5590}"; P=pl.slashclient.launcher
tap() { local xy; $A shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; xy=$($A shell cat /sdcard/u.xml | python -c "
import re,sys
s=sys.stdin.buffer.read().decode('utf-8'); t=sys.argv[1]
all=[(m[1],[int(x) for x in m.groups()[1:]]) for m in re.finditer(r'text=\"([^\"]*)\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',s)]
for n,b in [x for x in all if x[0]==t]+[x for x in all if t in x[0]]: print((b[0]+b[2])//2,(b[1]+b[3])//2); break
" "$1"); [ -n "$xy" ] && $A shell input tap $xy || echo "no \"$1\" on screen"; }
shot() { $A exec-out screencap -p > build/$1.png; }
# tapd <description>: like tap, by what a screen reader says
tapd() { local xy; $A shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; xy=$($A shell cat /sdcard/u.xml | python -c "
import re,sys
s=sys.stdin.buffer.read().decode('utf-8')
for m in re.finditer(r'content-desc=\"([^\"]*)\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',s):
    if sys.argv[1] in m[1]: a,b,c,d=map(int,m.groups()[1:]); print((a+c)//2,(b+d)//2); break
" "$1"); [ -n "$xy" ] && $A shell input tap $xy || echo "no \"$1\" on screen"; }
# find <text>: scrolls down until it is on screen
find() { local i; for i in 1 2 3 4 5 6 7 8; do $A shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; $A shell cat /sdcard/u.xml | grep -q "$1" && return; $A shell input swipe ${X:-500} ${Y1:-1500} ${X:-500} ${Y2:-900} 300; sleep .5; done; echo "never \"$1\""; }
