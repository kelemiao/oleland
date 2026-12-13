#!/usr/bin/env bash
# Assembles a throwaway copy of a Minecraft installation in which to run an Oleland release jar
# (the scenario "release", see ../README.md).
#
#   prepare-game.sh <original game directory> <destination> <minimal|full>
#
# Run it from Git Bash. The original is only read. "minimal" takes Fabric API alone to be beside the
# mod; "full" takes every mod jar that is active there, with the configurations and the options, so
# that the release jar is tried among the mods a player really has. Nothing of Oleland is taken.
#
# Next to the copy this writes classpath.txt, the class path as a launcher would build it.
set -euo pipefail
ORIG="$1"; DEST="$2"; MODE="$3"
VER="1.21.11-Fabric 0.19.3"
if [ -e "$DEST" ]; then echo "$DEST exists already"; exit 1; fi
case "$MODE" in minimal|full) ;; *) echo "minimal or full"; exit 1;; esac
for needed in "libraries" "assets" "versions/$VER/$VER.jar" "versions/$VER/$VER.json" "versions/$VER/$VER-natives"; do
  if [ ! -e "$ORIG/$needed" ]; then echo "$ORIG has no $needed"; exit 1; fi
done
mkdir -p "$DEST/game/mods" "$DEST/libraries" "$DEST/versions/$VER" "$DEST/results"
cp -r "$ORIG/libraries/." "$DEST/libraries/"
cp "$ORIG/versions/$VER/$VER.jar" "$ORIG/versions/$VER/$VER.json" "$DEST/versions/$VER/"
cp -r "$ORIG/versions/$VER/$VER-natives" "$DEST/natives"
cp -r "$ORIG/assets" "$DEST/assets"
if [ "$MODE" = full ]; then
  taken=0
  for jar in "$ORIG"/mods/*.jar; do
    case "$(basename "$jar")" in oleland-*) continue;; esac
    cp "$jar" "$DEST/game/mods/"; taken=$((taken+1))
  done
  cp -r "$ORIG/config" "$DEST/game/config"
  [ ! -d "$ORIG/defaultconfigs" ] || cp -r "$ORIG/defaultconfigs" "$DEST/game/defaultconfigs"
  cp "$ORIG/options.txt" "$DEST/game/options.txt"
  echo "mods taken: $taken"
else
  cp "$ORIG"/mods/fabric-api-*.jar "$DEST/game/mods/"
  echo "mods taken: Fabric API"
fi
python -I "$(dirname "$0")/write-classpath.py" "$ORIG/versions/$VER/$VER.json" "$(cygpath -m "$DEST/libraries")" "$(cygpath -m "$DEST/classpath.txt")" "$(cygpath -m "$DEST/versions/$VER/$VER.jar")"
du -sh "$DEST" | cut -f1
