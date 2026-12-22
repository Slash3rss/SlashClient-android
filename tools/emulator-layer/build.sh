#!/bin/bash
# Builds the emulator-only Vulkan layer into the debug app and turns it on: tools/emulator-layer/build.sh <serial>
set -e; cd "$(dirname "$0")/../.."
/d/Android/Sdk/ndk/30.0.16248370/toolchains/llvm/prebuilt/windows-x86_64/bin/clang++.exe --target=x86_64-linux-android29 -std=c++20 -O2 -fPIC -shared -static-libstdc++ -o app/src/debug/jniLibs/x86_64/libVkLayer_slash_push.so tools/emulator-layer/push.cpp
A="/d/Android/Sdk/platform-tools/adb -s $1"
$A shell 'settings put global enable_gpu_debug_layers 1; settings put global gpu_debug_app pl.slashclient.launcher; settings put global gpu_debug_layers VK_LAYER_SLASH_push'
