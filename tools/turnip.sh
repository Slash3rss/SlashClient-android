#!/bin/bash
# Mesa's open Vulkan driver for Adreno (Turnip), for phones whose own driver is too old (Driver.kt). Runs on Linux:
# tools/turnip.sh <Mesa from tools/fetch-sources.sh> <Linux NDK r27c>, result in the current folder.
# Wants meson ninja-build flex bison glslang-tools python3-mako python3-yaml python3-packaging.
set -e; MESA=$(realpath "$1"); N=$(realpath "$2")/toolchains/llvm/prebuilt/linux-x86_64/bin
cat > cross.ini <<X
[binaries]
c = '$N/aarch64-linux-android29-clang'
cpp = ['$N/aarch64-linux-android29-clang++', '-fno-exceptions', '-fno-unwind-tables', '-fno-asynchronous-unwind-tables', '-static-libstdc++', '-Wno-c++11-narrowing', '-Wno-everything']
ar = '$N/llvm-ar'
strip = '$N/llvm-strip'
pkg-config = '/bin/false'
[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'armv8'
endian = 'little'
X
[ -f out/build.ninja ] || meson setup out $MESA --cross-file cross.ini -Dbuildtype=release -Db_ndebug=true -Dplatforms=android -Dplatform-sdk-version=34 -Dandroid-stub=true \
  -Dgallium-drivers= -Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl -Degl=disabled -Dgbm=disabled -Dglx=disabled -Dopengl=false -Dgles1=disabled -Dgles2=disabled \
  -Dllvm=disabled -Dzstd=disabled -Dexpat=disabled -Dxmlconfig=disabled -Dbuild-tests=false -Dvideo-codecs= -Dshader-cache=enabled > setup.log 2>&1 || { tail -25 setup.log; exit 1; }
nice ninja -C out -j$(nproc) src/freedreno/vulkan/libvulkan_freedreno.so > build.log 2>&1 || { grep -E "error|FAILED" build.log | head -20; tail -3 build.log; exit 1; }
cp out/src/freedreno/vulkan/libvulkan_freedreno.so . && $N/llvm-strip --strip-unneeded libvulkan_freedreno.so; ls -la libvulkan_freedreno.so; $N/llvm-readelf -d libvulkan_freedreno.so | grep -E "NEEDED|SONAME"; $N/llvm-nm -D --defined-only libvulkan_freedreno.so
