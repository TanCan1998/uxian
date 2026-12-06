#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
DL=${DL:-$PWD/.tools}
KLIB=${KLIB:-$DL/kotlin/kotlinc/lib}
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
java -Xmx1g -XX:TieredStopAtLevel=1 -cp "$KLIB/*" \
  org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -jvm-target 17 -no-reflect \
  -classpath "$DL/android-all.jar" \
  app/src/main/kotlin/io/github/tancan1998/uxian/SplashTargets.kt tools/SplashTargetsTest.kt -d "$OUT"
java -cp "$OUT:$KLIB/kotlin-stdlib.jar:$DL/android-all.jar" io.github.tancan1998.uxian.SplashTargetsTestKt
