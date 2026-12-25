#!/bin/bash
# Downloads the library sources (exact versions of the trial) and the Android Java.
set -e; cd "$(dirname "$0")/.."; mkdir -p third_party downloads
get() { [ -d third_party/$1 ] || { git init -q third_party/$1; git -C third_party/$1 remote add origin $2; git -C third_party/$1 fetch -q --depth 1 origin $3; git -C third_party/$1 checkout -q FETCH_HEAD; }; }
get SDL https://github.com/libsdl-org/SDL 4efb4a0d95e8187a77f2574d197e6843e483c5bf
get SPIRV-Cross https://github.com/KhronosGroup/SPIRV-Cross 41c2648c7d1d45b9c97922af2f6ad75e26802c29
get freetype https://github.com/freetype/freetype d23519ac7554609760987cd1731b19795758fb82
get libffi https://github.com/libffi/libffi 720d8f0c4f3f9b22135ab766c47fb5769cfcd41f
get lwjgl3 https://github.com/LWJGL/lwjgl3 30fac9b95f99cda97312232be25ba55297bf9951
# for the game versions before 26.3
get lwjgl3-3.3.3 https://github.com/LWJGL/lwjgl3 f0ec1437a6149dae00eaa27c47268e5e4efb129f
get lwjgl3-3.4.1 https://github.com/LWJGL/lwjgl3 b800ccffab14396fc529ddb6c931b7c5c5226763
get openal-soft https://github.com/kcat/openal-soft dc7d7054a5b4f3bec1dc23a42fd616a0847af948
get shaderc https://github.com/google/shaderc 159cccb8c9cd6df56050da7c9c8b205c51c878ed
# 25.1 is the last Mesa whose Zink works on phones without VK_EXT_robustness2 (Mali-G57): do not move past it without checking
get mesa https://gitlab.freedesktop.org/mesa/mesa.git 4a433b82f7c88ebecda1af6b1da69440b2a6ceb4
(cd third_party/shaderc && $([ $(uname) = Linux ] && echo python3 || echo python) utils/git-sync-deps)
# our own driver for phones whose Adreno driver is too old: tools/turnip.sh builds Mesa's, libadrenotools loads it
get libadrenotools https://github.com/bylaws/libadrenotools 8fae8ce254dfc1344527e05301e43f37dea2df80
git -C third_party/libadrenotools submodule update -q --init --depth 1
get zlib https://github.com/madler/zlib 51b7f2abdade71cd9bb0e7a373ef2610ec6f9daf
JAVA=https://github.com/AngelAuraMC/angelauramc-openjdk-build/releases/download
for v in 25 8; do for a in ${ARCH:-arm64 x86_64}; do f=jre$v-android-$a.tar.xz # 8 is for Forge before 1.17
  [ -f downloads/$f ] || curl -fsSL --retry 3 -o downloads/$f $JAVA/download_jre$v/$f; done; done
echo "d3eb7afe2240c26728a1bb440502c5f18ac3883e932d202dd7f0c9bcbbce4c37 downloads/jre25-android-arm64.tar.xz
7fca862ee1b2d5fe23cd9c9c3d9b7ad3c241947ad1a6cc9464ef2e674867105d downloads/jre25-android-x86_64.tar.xz
9a59124d9791957d55c68be664ab76831f336cf2e1e1cd4414220c6fdbf0e06d downloads/jre8-android-arm64.tar.xz
b1fbcef4965c17925894febe8216d089c6dd47b37950b5f945a89616443c1d0e downloads/jre8-android-x86_64.tar.xz" | sha256sum -c --ignore-missing
[ -f downloads/jna.aar ] || curl -fsSL -o downloads/jna.aar https://repo1.maven.org/maven2/net/java/dev/jna/jna/5.17.0/jna-5.17.0.aar
# only used while building Mesa, nothing of it ends up in the app
[ $(uname) = Linux ] || [ -d downloads/flex ] || { curl -fsSL -o downloads/win_flex_bison-2.5.26.zip https://github.com/lexxmark/winflexbison/releases/download/v2.5.26/win_flex_bison-2.5.26.zip
  echo "d6b348e63ef2a1101298ace92f70db4ce917af9ac85afd4e822bea9aa7f9e18a downloads/win_flex_bison-2.5.26.zip" | sha256sum -c && unzip -q downloads/win_flex_bison-2.5.26.zip -d downloads/flex; }
