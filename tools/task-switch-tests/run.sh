#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
DL=${DL:-$PWD/.tools}
KLIB=${KLIB:-$DL/kotlin/kotlinc/lib}
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
CP="build/new/classes:$DL/android-all.jar:$DL/lxaar/classes.jar:$DL/lxsvc/classes.jar:$DL/nanohttpd.jar"
java -Xmx1g -XX:TieredStopAtLevel=1 -cp "$KLIB/*" \
  org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -jvm-target 17 -no-reflect \
  -classpath "$CP" -Xfriend-paths=build/new/classes tools/task-switch-tests/Test.kt -d "$OUT"
java -cp "$OUT:$CP:$KLIB/kotlin-stdlib.jar" io.github.tancan1998.uxian.TestKt
