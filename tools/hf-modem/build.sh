#!/bin/sh
# Builds the HF modem library, libxara_ffi.so, from XARA's source at the commit below, and puts it in the app.
#
#   tools/hf-modem/build.sh            arm64-v8a, into app/src/main/jniLibs (this is what the app ships)
#   tools/hf-modem/build.sh x86_64 DIR x86_64 into DIR/x86_64, for trying the app on an emulator only
#
# Needs git, the Android NDK 28.2.13676358 (r28c) in ANDROID_NDK_HOME, and Rust 1.101.0 with the target
# aarch64-linux-android (or x86_64-linux-android). Used in Git Bash on Windows; Linux and
# macOS should work too, but haven't been tried.
# WORK (default: build/hf-modem) holds the source and the build.
# Building twice in different folders gave the same file. XARA is under the MIT License; see THIRD-PARTY-NOTICES.md.
set -eu
REPO=https://github.com/NR5P/xara
COMMIT=d4c1ef74196a3e563f07faf44bceb762f8032ea2

root=$(cd "$(dirname "$0")/../.." && pwd)
abi=${1:-arm64-v8a}
out=${2:-$root/app/src/main/jniLibs}
work=${WORK:-$root/build/hf-modem}
case $abi in
arm64-v8a) target=aarch64-linux-android ;;
x86_64) target=x86_64-linux-android; [ $# -ge 2 ] || { echo "give a folder: x86_64 must not go in the app" >&2; exit 2; } ;;
*) echo "unknown ABI $abi" >&2; exit 2 ;;
esac
[ -d "${ANDROID_NDK_HOME:-}" ] || { echo "set ANDROID_NDK_HOME to NDK 28.2.13676358" >&2; exit 1; }

mkdir -p "$work" "$out/$abi"
[ -d "$work/xara/.git" ] || git clone -q -c core.autocrlf=false "$REPO" "$work/xara"
git -C "$work/xara" checkout -q "$COMMIT"
[ -z "$(git -C "$work/xara" status --porcelain)" ] || { echo "$work/xara has changes; delete it and try again" >&2; exit 1; }

case $(uname -s) in
Darwin) host=darwin-x86_64 ext= ;;
Linux) host=linux-x86_64 ext= ;;
*) host=windows-x86_64 ext=.cmd ;;
esac
native() { command -v cygpath >/dev/null && cygpath -m "$1" || printf %s "$1"; }
bin=$(native "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$host/bin")
src=$(native "$work/xara")
cargo_home=$(native "${CARGO_HOME:-$HOME/.cargo}")
var=$(echo "$target" | tr a-z- A-Z_)
export "CARGO_TARGET_${var}_LINKER=$bin/${target}33-clang$ext"
# 16 KB pages, and no paths from this computer in the library.
export "CARGO_TARGET_${var}_RUSTFLAGS=-Clink-arg=-Wl,-z,max-page-size=16384 -Clink-arg=-Wl,--build-id=none --remap-path-prefix=$src=xara --remap-path-prefix=$cargo_home=cargo"
export CARGO_PROFILE_RELEASE_STRIP=symbols CARGO_PROFILE_RELEASE_LTO=fat CARGO_PROFILE_RELEASE_CODEGEN_UNITS=1
# No "registered" feature: the speeds meant for people with a VARA licence are left out of the library altogether.
cargo build --locked --release --manifest-path "$src/Cargo.toml" --target-dir "$(native "$work/target")" -p xara-ffi --target "$target"
cp "$work/target/$target/release/libxara_ffi.so" "$out/$abi/"
sha256sum "$out/$abi/libxara_ffi.so"
