#!/bin/bash
# Builds every native library for one ABI into app/src/main/jniLibs: native/build.sh x86_64|arm64-v8a [only this one]
set -e
cd "$(dirname "$0")/.."
ABI=$1; NDK=D:/Android/Sdk/ndk/30.0.16248370; OUT=app/src/main/jniLibs/$ABI; B=build/native-$ABI
mkdir -p $OUT $B
build() { # name, source, targets, options...
  local n=$1 s=$2 t=$3; shift 3
  [ -z "$ONLY" ] || [ "$ONLY" = $n ] || return 0
  { cmake -G Ninja -S $s -B $B/$n -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake -DANDROID_ABI=$ABI \
    -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 "$@" && ninja -C $B/$n -j5 $t; } > $B/$n.log 2>&1 \
    && echo "ok $n" || { echo "FAIL $n"; grep -E "error|Error" $B/$n.log | head -20; }
}
ONLY=$2
build sdl third_party/SDL SDL3-shared -DSDL_SHARED=ON -DSDL_STATIC=OFF -DSDL_TEST_LIBRARY=OFF
build slash native "" "-DSDL3=$PWD/$B/sdl/libSDL3.so" & # after SDL, which its GLFW uses
build openal third_party/openal-soft OpenAL -DALSOFT_UTILS=OFF -DALSOFT_EXAMPLES=OFF -DALSOFT_TESTS=OFF -DALSOFT_BACKEND_OPENSL=ON "-DCMAKE_CXX_FLAGS=-include stdlib.h" &
build freetype third_party/freetype freetype -DBUILD_SHARED_LIBS=ON -DFT_DISABLE_ZLIB=ON -DFT_DISABLE_BZIP2=ON -DFT_DISABLE_PNG=ON -DFT_DISABLE_HARFBUZZ=ON -DFT_DISABLE_BROTLI=ON &
build spvc third_party/SPIRV-Cross spirv-cross-c-shared -DSPIRV_CROSS_SHARED=ON -DSPIRV_CROSS_STATIC=ON -DSPIRV_CROSS_CLI=OFF -DSPIRV_CROSS_ENABLE_TESTS=OFF &
# the game (from 26.4 on) also calls the shader checker inside, parts of which the linker would drop as unused
build shaderc third_party/shaderc shaderc_shared -DSHADERC_SKIP_TESTS=ON -DSHADERC_SKIP_EXAMPLES=ON -DSHADERC_SKIP_COPYRIGHT_CHECK=ON "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-u,spvSoftwareVersionString,-u,spvFuzzerOptionsCreate,-u,spvReducerOptionsCreate" &
[ $ABI != arm64-v8a ] || build adrenotools third_party/libadrenotools "" -DBUILD_SHARED_LIBS=ON &
wait
STRIP=$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe
put() { cp "$(ls $B/$1 | head -1)" $OUT/$2 && $STRIP --strip-unneeded $OUT/$2; }
for l in lwjgl lwjgl_opengl lwjgl_stb lwjgl_vma lwjgl_tinyfd lwjgl333 lwjgl333_opengl lwjgl333_stb lwjgl341_vma glfw slashgame slashvulkan slashz; do put slash/lib$l.so lib$l.so; done
put sdl/libSDL3.so libSDL3.so
if [ $ABI = arm64-v8a ]; then # the driver itself comes from tools/turnip.sh
  put slash/libslashdriver.so libslashdriver.so
  put adrenotools/libadrenotools.so libadrenotools.so
  for l in hook_impl main_hook; do put adrenotools/src/hook/lib$l.so lib$l.so; done
fi
put openal/libopenal.so libopenal.so
put freetype/libfreetype.so libfreetype.so
put spvc/libspirv-cross-c-shared.so libspirv-cross.so
put shaderc/libshaderc/libshaderc_shared.so libshaderc.so
unzip -p downloads/jna.aar jni/$ABI/libjnidispatch.so > $OUT/libjnidispatch.so
T=$ABI; [ $ABI = arm64-v8a ] && T=aarch64
cp $NDK/toolchains/llvm/prebuilt/windows-x86_64/sysroot/usr/lib/$T-linux-android/libc++_shared.so $OUT/ # the Java needs it
ls -la $OUT
