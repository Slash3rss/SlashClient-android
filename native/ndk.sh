# The NDK and its programs, for the scripts here: on Linux say where it is with ANDROID_NDK
case $(uname) in Linux) HOST=linux-x86_64 EXE= ;; *) HOST=windows-x86_64 EXE=.exe ;; esac
NDK=${ANDROID_NDK:-D:/Android/Sdk/ndk/30.0.16248370}; BIN=$NDK/toolchains/llvm/prebuilt/$HOST/bin
