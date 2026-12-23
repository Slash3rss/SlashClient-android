#!/bin/bash
# Builds the test of libslashgl.so and runs it: native/gl/test/run.sh x86_64|arm64-v8a [adb device]
# Without a device it only builds, into build/native-<abi>/gltest. On the emulator it runs twice, the second time with
# only what the weakest tablet has (tablet.cpp).
set -e
cd "$(dirname "$0")/../../.."
ABI=$1; DEV=$2; BIN=D:/Android/Sdk/ndk/30.0.16248370/toolchains/llvm/prebuilt/windows-x86_64/bin
SO=${OUT:-app/src/main/jniLibs/$ABI}/libslashgl.so; D=build/native-$ABI/gltest; T=$ABI; [ $ABI = arm64-v8a ] && T=aarch64
mkdir -p $D
$BIN/clang --target=$T-linux-android29 -O2 native/gl/test/test.c -o $D/gltest $SO -lmediandk -landroid -lnativewindow -ldl -Wl,-rpath,'$ORIGIN'
$BIN/clang++ --target=$T-linux-android29 -std=c++20 -O2 -shared -fPIC -static-libstdc++ native/gl/test/tablet.cpp -o $D/libtablet.so -ldl
cp $SO $D/
[ -n "$DEV" ] || exit 0
export MSYS_NO_PATHCONV=1
adb="D:/Android/Sdk/platform-tools/adb.exe -s $DEV"; R=/data/local/tmp/grafika
$adb shell "rm -rf $R; mkdir -p $R"
$adb push $(pwd -W)/$D/. $R/ > /dev/null
run() { echo "== $1"; $adb shell "cd $R && chmod 755 gltest && $2 MESA_SHADER_CACHE_DIR=$R/cache ./gltest"; }
run "this device"
[ $ABI != x86_64 ] || run "like the tablet" "SLASHGL_VULKAN=$R/libtablet.so"
