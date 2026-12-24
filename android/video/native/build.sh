#!/usr/bin/env bash
set -euo pipefail
mode=${1:?host or android}
root=$(cd "$(dirname "$0")/.." && pwd)
work=${RACECAM_SRT_BUILD_DIR:?set build directory}
mkdir -p "$work"; work=$(cd "$work" && pwd)
srt="$work/srt"; prefix="$work/srt-prefix"
git clone --depth 1 --branch v1.5.7 https://github.com/Haivision/srt.git "$srt"
test "$(git -C "$srt" rev-parse HEAD)" = 899348d8318eb9a3c5a5b6ec43c4a1114288773a
common=(-DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DENABLE_SHARED=OFF -DENABLE_STATIC=ON -DENABLE_APPS=OFF -DENABLE_TESTING=OFF -DENABLE_ENCRYPTION=ON -DUSE_ENCLIB=openssl-evp -DCMAKE_INSTALL_LIBDIR=lib -DCMAKE_INSTALL_PREFIX="$prefix")
if [[ $mode == host ]]; then
  cmake -S "$srt" -B "$work/build" "${common[@]}"
  cmake --build "$work/build" --parallel 2
  cmake --install "$work/build"
  g++ -std=c++17 -shared -fPIC -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" -I"$prefix/include" "$root/native/srt_jni.cpp" "$prefix/lib/libsrt.a" -lssl -lcrypto -pthread -ldl -Wl,--exclude-libs,ALL -o "$work/libracecam_srt.so"
elif [[ $mode == android ]]; then
  ndk="${ANDROID_NDK_ROOT:?set NDK r27d location}"
  grep -q 'Pkg.Revision = 27.3.13750724' "$ndk/source.properties"
  export ANDROID_NDK_HOME="$ndk"
  export PATH="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH"
  openssl="$work/openssl"; ssl="$work/ssl-prefix"
  git clone --depth 1 --branch openssl-3.5.10 https://github.com/openssl/openssl.git "$openssl"
  test "$(git -C "$openssl" rev-parse HEAD)" = 938b2b47eb2a7c2d12fd0f23aa14b560249883ca
  (cd "$openssl"; ./Configure android-arm64 -D__ANDROID_API__=26 no-shared no-tests no-apps --prefix="$ssl" --libdir=lib; make -j2 build_libs; make install_dev)
  cmake -S "$srt" -B "$work/build" "${common[@]}" -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static -DUSE_OPENSSL_PC=OFF -DOPENSSL_USE_STATIC_LIBS=TRUE -DOPENSSL_ROOT_DIR="$ssl" -DOPENSSL_INCLUDE_DIR="$ssl/include" -DOPENSSL_CRYPTO_LIBRARY="$ssl/lib/libcrypto.a" -DOPENSSL_SSL_LIBRARY="$ssl/lib/libssl.a"
  cmake --build "$work/build" --parallel 2
  cmake --install "$work/build"
  aarch64-linux-android26-clang++ -std=c++17 -shared -fPIC -static-libstdc++ -I"$prefix/include" "$root/native/srt_jni.cpp" "$prefix/lib/libsrt.a" "$ssl/lib/libssl.a" "$ssl/lib/libcrypto.a" -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384 -ldl -llog -landroid -o "$work/libracecam_srt.so"
  llvm-readelf -h "$work/libracecam_srt.so" | grep AArch64
  llvm-nm -D "$work/libracecam_srt.so" | grep ' T Java_org_sailinguk_racecam_video_NativeSrtPublisher_native'
else
  exit 2
fi
