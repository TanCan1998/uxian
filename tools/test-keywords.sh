#!/bin/sh
# 关键词过滤的纯逻辑回归：不依赖宿主，直接编译 KeywordRules + 测试。
# CI 用仓库内 .tools；本机可传 DL=/tmp/dl 且用 STUB_DIR 指向 android.util.TextUtils 等桩（见注释）。
set -eu
cd "$(dirname "$0")/.."
DL=${DL:-$PWD/.tools}
KLIB=${KLIB:-$DL/kotlin/kotlinc/lib}
STUB=${STUB_DIR:-}
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
SRC="app/src/main/kotlin/io/github/tancan1998/uxian/KeywordRules.kt app/src/main/kotlin/io/github/tancan1998/uxian/Prefs.kt tools/KeywordRulesTest.kt"
if [ -n "$STUB" ]; then SRC="$SRC $STUB/Stub.kt"; fi
java -Xmx1g -XX:TieredStopAtLevel=1 -cp "$KLIB/*" \
  org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -jvm-target 17 -no-reflect \
  -classpath "$DL/android-all.jar" $SRC -d "$OUT"
java -cp "$OUT:$KLIB/kotlin-stdlib.jar:$DL/android-all.jar" io.github.tancan1998.uxian.KeywordRulesTestKt
