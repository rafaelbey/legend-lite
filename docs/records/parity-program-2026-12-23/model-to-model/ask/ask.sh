#!/bin/bash
# Asks lite a file of questions in seconds, with no Bazel run: for trying a change, or a doubt, before its tests.
#   bazel build //core:core_tests_integration     once in a checkout, and after a merge of main: the jars this reads
#   ask.sh build <name>                           this checkout's core, compiled into a folder of its own: half a minute
#   ask.sh <name> <questions> [h2|sqlite]         the answers; on DuckDB where no database is named
# Builds stay beside each other in $ASK (/tmp/ask-lite), so that two versions can be asked the same questions, and the
# answers compared with diff. A run takes up to 1.5 GB.
set -e
repo=$(git -C "$(dirname "$0")" rev-parse --show-toplevel); here=$(cd "$(dirname "$0")" && pwd); ASK=${ASK:-/tmp/ask-lite}
run=$repo/bazel-bin/core/core_tests_integration.runfiles
jdk=$(dirname "$(readlink -f "$(find "$run"/rules_java++toolchains+remotejdk*/bin/java | head -1)")")
jars=$(find -L "$run" -name '*.jar' | sort | tr '\n' ':')
if [ "$1" = build ]; then
  out=$ASK/$2; rm -rf "$out"; mkdir -p "$out"
  find "$repo/core/src/main/java" -name '*.java' | grep -v 'platform/\(ImplementationTable\|DeclarationTable\).java' > "$out.files"
  env -u JAVA_TOOL_OPTIONS "$jdk/javac" -J-Xmx1400m -proc:none -nowarn -implicit:none -d "$out" -cp "$jars" "@$out.files" "$here/Ask.java"
  cp -r "$repo/core/src/main/resources/." "$out/"; echo "built $out"; exit
fi
exec env -u JAVA_TOOL_OPTIONS timeout "${T:-110}" "$jdk/java" -Xmx1500m -XX:+UseSerialGC -Duser.timezone=GMT -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 \
  --enable-native-access=ALL-UNNAMED -Dlegend.duckdb.library="$(find -L "$run/_main/duckdb" -name 'libduckdb_java*' | head -1)" \
  ${3:+-Dlegend.test.lane=$3} -cp "$ASK/$1:$jars" Ask "$2"
