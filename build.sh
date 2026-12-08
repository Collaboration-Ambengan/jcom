#!/bin/sh
# Build jcom jars into build/: jcom-<version>.jar (library + WinMDDump),
# jcom-<version>-sources.jar and jcom-<version>-tests.jar (jcom.test).
# Needs a JDK 22+ (javac and jar on PATH, or JAVA_HOME set). Runs on Linux and macOS;
# on Windows use build.cmd.
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
SRC=$(dirname "$HERE")                     # directory that contains jcom/
VER=$(cat "$HERE/VERSION")
BIN=${JAVA_HOME:+$JAVA_HOME/bin/}
OUT="$HERE/build"
rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/test-classes"

cd "$SRC"
MAIN=$(find jcom -name '*.java' -not -path 'jcom/test/*' -not -path 'jcom/build/*')
"${BIN}javac" --release 22 -nowarn -d "$OUT/classes" $MAIN
"${BIN}javac" --release 22 -nowarn -cp "$OUT/classes" -d "$OUT/test-classes" jcom/test/*.java
cp "$HERE/LICENSE_APACHEv2.txt" "$OUT/classes/"

"${BIN}jar" --create --file "$OUT/jcom-$VER.jar" --main-class jcom.WinMDDump -C "$OUT/classes" .
"${BIN}jar" --create --file "$OUT/jcom-$VER-tests.jar" -C "$OUT/test-classes" .
cd "$SRC" && "${BIN}jar" --create --file "$OUT/jcom-$VER-sources.jar" jcom/LICENSE_APACHEv2.txt $MAIN
echo "Built:"; ls -1 "$OUT"/*.jar
