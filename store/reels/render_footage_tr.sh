#!/bin/bash
# Renders everything the seven Turkish reels are cut from, with the game's own code, then cuts them.
# About 20 minutes of software GL and 10 of editing on a 4-core machine.
#   store/reels/render_footage_tr.sh [work dir] [extra gradle args, e.g. --init-script mirror.gradle.kts]
# The first reel's clips (render_footage.sh) are not needed.
set -e
cd "$(dirname "$0")/../.."
WORK=${1:-/tmp/leftsix-reel-tr}; shift || true
mkdir -p "$WORK"
gradle "$@" :render:test --tests '*ReelTest*' -Preel="$WORK" -Preel.set=tr -q
gradle "$@" :app:testDebugUnitTest --tests '*ReelTabletTest*' --tests '*ReelScreensTest*' -Preel="$WORK" --rerun -q
gradle "$@" :audio:test --tests '*ReelSoundTest*' -Preel="$WORK" -q
python3 store/reels/make_reels_tr.py --clips "$WORK/clips" --work "$WORK/work"
