#!/bin/sh
# Builds the test tool in bridge/ for this computer, against the same XARA source as build.sh (run that first).
# Then run two real modems through a whole mail session (it takes a few minutes, in real time):
#   HF_MODEM_BRIDGE=<the path printed here> ./gradlew testDebugUnitTest --tests '*RealModemTest'
set -eu
root=$(cd "$(dirname "$0")/../.." && pwd)
work=${WORK:-$root/build/hf-modem}
[ -d "$work/xara" ] || { echo "run tools/hf-modem/build.sh first" >&2; exit 1; }
mkdir -p "$work/bridge"
cp -R "$root/tools/hf-modem/bridge/." "$work/bridge/"
native() { command -v cygpath >/dev/null && cygpath -m "$1" || printf %s "$1"; }
# --offline and XARA's own lock file: only packages build.sh already fetched, at the same versions.
cp "$work/xara/Cargo.lock" "$work/bridge/Cargo.lock"
cargo build --offline --release --manifest-path "$(native "$work/bridge/Cargo.toml")" --target-dir "$(native "$work/bridge-target")"
ls "$(native "$work/bridge-target/release")"/hf-modem-bridge* | grep -vE '\.(d|pdb)$'
