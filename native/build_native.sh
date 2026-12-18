#!/usr/bin/env bash
# Build semua biner native ACORLINK (arm64) pakai NDK + sumber tinyalsa.
# Sumber asli AndroLink (androlink_engine, router, monitor_mixer, androlink_test) tidak diubah.
# Sumber baru: acor_sink, acor_src (jembatan ALSA untuk Pipeline).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="${1:-$HERE/../bin}"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_ROOT:-}}}"
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then
  NDK="$(ls -d "${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"/ndk/* | sort -V | tail -1)"
fi
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC="$BIN/aarch64-linux-android29-clang"
W="$(mktemp -d)"
git clone --depth 1 --branch v1.1.1 https://github.com/tinyalsa/tinyalsa "$W/ta" \
  || git clone --depth 1 https://github.com/tinyalsa/tinyalsa "$W/ta"
TA="$W/ta"
mkdir -p "$W/src" "$W/obj" "$W/shim" "$OUT"
# salinan sementara; header mini diganti header tinyalsa asli
cp "$HERE"/*.c "$W/src/"
cat > "$W/shim/tinyalsa_min.h" <<'EOT'
#ifndef TINYALSA_MIN_H
#define TINYALSA_MIN_H
#if __has_include(<tinyalsa/asoundlib.h>)
#include <tinyalsa/asoundlib.h>
#else
#include <tinyalsa/pcm.h>
#include <tinyalsa/mixer.h>
#endif
#endif
EOT
for f in silence_size avail_min silence_threshold; do
  if ! grep -rq "$f" "$TA/include"; then sed -i "/\.$f/d" "$W/src/"*.c; fi
done
CF="-O2 -Wno-everything -I$TA/include -I$W/shim"
for c in "$TA"/src/*.c; do $CC $CF -c "$c" -o "$W/obj/$(basename "$c").o"; done
for p in androlink_engine router monitor_mixer androlink_test acor_sink acor_src; do
  $CC $CF "$W/src/$p.c" "$W/obj/"*.o -o "$OUT/$p" -lm -ldl
  "$BIN/llvm-strip" "$OUT/$p" || true
  echo "OK $p"
done
