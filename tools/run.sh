#!/bin/bash
# Installs the app, its Java and the game on a device and starts it: tools/run.sh <adb serial> [--files]
set -e; export MSYS_NO_PATHCONV=1
cd "$(dirname "$0")/.."
A="/d/Android/Sdk/platform-tools/adb -s $1"; P=pl.slashclient.launcher 
$A install -r app/build/outputs/apk/debug/app-debug.apk
if [ "$2" = --files ]; then
  case "$($A shell getprop ro.product.cpu.abi | tr -d '\r')" in arm64*) J=arm64;; *) J=x86_64;; esac
  xz -dc downloads/jre25-android-$J.tar.xz | gzip -1 > downloads/jre-$J.tar.gz
  $A push downloads/jre-$J.tar.gz /data/local/tmp/jre.tar.gz
  $A shell "run-as $P sh -c 'rm -rf files/jre; mkdir -p files/jre; tar xzf /data/local/tmp/jre.tar.gz -C files/jre'; rm /data/local/tmp/jre.*"
  tar cf downloads/game.tar -C downloads game
  $A push downloads/game.tar /data/local/tmp/game.tar
  $A shell "run-as $P tar xf /data/local/tmp/game.tar -C files; rm /data/local/tmp/game.tar"
fi
$A shell am force-stop $P; $A logcat -c
$A shell am start -n $P/.GameActivity
