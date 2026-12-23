#!/bin/bash
# OpenGL for the older game versions (Mesa's Zink with our slashgl.c): native/gl/build.sh x86_64|arm64-v8a
# Wants Mesa in third_party/mesa (or MESA=...) and win_flex_bison in downloads/flex (or FLEX=...), see tools/fetch-sources.sh.
set -e
cd "$(dirname "$0")/../.."
ABI=$1; NDK=D:/Android/Sdk/ndk/30.0.16248370; BIN=$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin
ROOT=$(pwd -W); B=$ROOT/build/native-$ABI/gl; MESA=${MESA:-$ROOT/third_party/mesa}; FLEX=${FLEX:-$ROOT/downloads/flex}; PY=build/meson
OUT=${OUT:-app/src/main/jniLibs/$ABI}
T=$ABI; [ $ABI = arm64-v8a ] && T=aarch64
[ -d $PY ] || { py -3 -m venv $PY && $PY/Scripts/python -m pip install -q meson==1.9.1 mako==1.3.10 packaging==25.0 pyyaml==6.0.3; }
mkdir -p $B $OUT
# only when it is not in yet: touched files would make Mesa build from the start
git -C $MESA apply -R --check $ROOT/native/gl/mesa.patch 2> /dev/null || {
  git -C $MESA reset -q --hard && git -C $MESA clean -qfd src/gallium/targets && git -C $MESA apply --whitespace=nowarn $ROOT/native/gl/mesa.patch; }
cp native/gl/slashgl.{c,h,sym} $MESA/src/gallium/targets/slashgl/
cat > $B.ini <<X
[binaries]
c = ['$BIN/clang.exe', '--target=$T-linux-android29']
cpp = ['$BIN/clang++.exe', '--target=$T-linux-android29']
ar = '$BIN/llvm-ar.exe'
nm = '$BIN/llvm-nm.exe'
strip = '$BIN/llvm-strip.exe'
[built-in options]
c_args = ['-DVK_USE_PLATFORM_ANDROID_KHR', '-idirafter', '$MESA/include/android_stub']
cpp_args = ['-DVK_USE_PLATFORM_ANDROID_KHR', '-idirafter', '$MESA/include/android_stub']
cpp_link_args = ['-static-libstdc++']
[host_machine]
system = 'android'
cpu_family = '$T'
cpu = '$T'
endian = 'little'
X
export PATH="$(pwd)/$PY/Scripts:$(cygpath -u $FLEX):$PATH" PYTHONUTF8=1 NINJA="$(cygpath -m "$(command -v ninja)")"
[ -f $B/build.ninja ] || meson setup $B $MESA --cross-file $B.ini -Dbuildtype=release -Db_ndebug=true -Dgallium-drivers=zink -Dvulkan-drivers= -Dplatforms= \
  -Degl=disabled -Dglx=disabled -Dgbm=disabled -Dgles1=disabled -Dgles2=disabled -Dopengl=true -Dllvm=disabled -Dzstd=disabled -Dzlib=enabled \
  -Dexpat=disabled -Dxmlconfig=disabled -Dbuild-tests=false -Dvideo-codecs= > $B.log 2>&1 || { tail -20 $B.log; exit 1; }
ninja -C $B -j6 -k 0 src/gallium/targets/slashgl/libslashgl.so > $B.log 2>&1 || { grep -E "error|FAILED" $B.log | head -20; exit 1; }
cp $B/src/gallium/targets/slashgl/libslashgl.so $OUT/ && $BIN/llvm-strip.exe --strip-unneeded $OUT/libslashgl.so && ls -la $OUT/libslashgl.so
