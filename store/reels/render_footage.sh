#!/bin/bash
# Renders the promo reel's footage, tablets and engine sound from the game's own code, then cuts
# the reels. About 4 minutes of software GL and 3 of editing on a 4-core machine.
#   store/reels/render_footage.sh [work dir] [extra gradle args, e.g. --init-script mirror.gradle.kts]
set -e
cd "$(dirname "$0")/../.."
WORK=${1:-/tmp/leftsix-reel}; shift || true
mkdir -p "$WORK"
gradle "$@" :render:test --tests '*ReelTest*' -Preel="$WORK" -q
gradle "$@" :app:testDebugUnitTest --tests '*ReelTabletTest*' -Preel="$WORK" --rerun -q
gradle "$@" :audio:test --tests '*ReelSoundTest*' -Preel="$WORK" -q
python3 store/reels/make_reel.py --clips "$WORK/clips" --work "$WORK/work"
