#!/usr/bin/env bash
# Spike S4 of docs/ARROW_DATA_PATH_PLAN_2026_12_06.md (P1, measure only): 515 MB of off-heap memory served through the
# JDK's com.sun.net.httpserver (chunked, heap copies, with and without P0's WriteStall) and through a Jetty 12 core
# Handler, to 1 and 8 clients on loopback; the client in its own process. Reproduces every timed number of
# docs/records/arrow-p1-spikes-2026-12-08/S4-jdk-vs-jetty.md from a cold shell, with no arguments:
#
#   spikes/arrow-p1/s4/run-timings.sh
#
# It downloads the five pinned jars from Maven Central into an empty directory of its own (each checked against its
# sha256), compiles the spike with the product's own WriteStall.java, starts six servers (each its own JVM, an
# ephemeral loopback port), and runs the client: every server checked once (CRC32C of every byte, untimed), warmed,
# then S4_REPS repetitions round-robin. It prints each number with its unit, then the median and the minimum.
#
# Optional environment: S4_REPS (default 7, at least 5), S4_JAVA_HOME (default Temurin 25 below), S4_JARS (a
# directory already holding the five jars; checked by sha256 all the same), S4_KEEP=1 (keep the work directory).
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$HERE/../../.." && pwd)"
JAVA_HOME="${S4_JAVA_HOME:-/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home}"
REPS="${S4_REPS:-7}"
if [ "$REPS" -lt 5 ]; then
  echo "S4_REPS must be at least 5" >&2
  exit 2
fi
WORK="$(mktemp -d "${TMPDIR:-/tmp}/legend-s4.XXXXXX")"
JARS="${S4_JARS:-$WORK/jars}"
PIDS=()

cleanup() {
  for p in "${PIDS[@]:-}"; do
    [ -n "$p" ] && kill "$p" 2>/dev/null || true
  done
  if [ "${S4_KEEP:-0}" != 1 ]; then
    rm -rf "$WORK"
  else
    echo "# work directory kept: $WORK"
  fi
}
trap cleanup EXIT

# The five jars, pinned (Jetty 12.1.16, the latest Jetty 12 on Maven Central on 2026-12-08; slf4j-api 2.0.20, the
# version Jetty 12.1.16's parent POM names). sha256 computed on download, each file's sha1 checked against Maven
# Central's .sha1 on 2026-12-08.
M=https://repo1.maven.org/maven2
JAR_LIST="
$M/org/eclipse/jetty/jetty-server/12.1.16/jetty-server-12.1.16.jar 3cd4768b25c1e7d764585e485ea1a5e6bfcb3140bb8751a6cf11bec4bdd6ccd9
$M/org/eclipse/jetty/jetty-http/12.1.16/jetty-http-12.1.16.jar cf30fbee766db7c495bfdb6e3057a46be9704a3add47165ecb3eeb4a6b468613
$M/org/eclipse/jetty/jetty-io/12.1.16/jetty-io-12.1.16.jar ade89a3ef354f37e04db012b22aaf611ee9abc8b7fa419c69e9913fd9d42e3c9
$M/org/eclipse/jetty/jetty-util/12.1.16/jetty-util-12.1.16.jar 6c9e18106ab47835af6c5ae51c10b8a2029b75abfe8e1d992508d8639b140fe7
$M/org/slf4j/slf4j-api/2.0.20/slf4j-api-2.0.20.jar 7e1446499b359675d8aabe6af2de86b85e72ae8a2a932c0b40d0e5ba57097439
"
mkdir -p "$JARS"
CP=""
while read -r url sha; do
  [ -z "$url" ] && continue
  f="$JARS/$(basename "$url")"
  if [ ! -f "$f" ]; then
    curl -fsS -o "$f" "$url"
  fi
  got="$(shasum -a 256 "$f" | cut -d' ' -f1)"
  if [ "$got" != "$sha" ]; then
    echo "sha256 mismatch for $f: $got, pinned $sha" >&2
    exit 1
  fi
  CP="$CP:$f"
done <<< "$JAR_LIST"
CP="${CP#:}"

echo "# machine: $(sysctl -n machdep.cpu.brand_string 2>/dev/null || uname -m), $(sysctl -n hw.ncpu 2>/dev/null) cores," \
  "$(( $(sysctl -n hw.memsize 2>/dev/null || echo 0) / 1073741824 )) GB; $(sw_vers -productName 2>/dev/null) $(sw_vers -productVersion 2>/dev/null)"
echo "# java: $("$JAVA_HOME/bin/java" -version 2>&1 | sed -n 1p); commit $(git -C "$ROOT" rev-parse --short HEAD 2>/dev/null || echo '?')"
echo "# what else was running at the start (ps -Ao pcpu,comm -r | head):"
ps -Ao pcpu,comm -r | awk 'NR <= 10' | sed 's/^/#   /'

mkdir -p "$WORK/classes"
"$JAVA_HOME/bin/javac" --release 25 -nowarn -d "$WORK/classes" -cp "$CP" \
  "$ROOT/base/src/main/java/com/legend/base/Nullable.java" \
  "$ROOT/core/src/main/java/com/legend/server/WriteStall.java" \
  "$HERE/src/s4/Payload.java" "$HERE/src/s4/S4Client.java" "$HERE/src/s4/S4JettyServer.java" \
  "$HERE/src/com/legend/server/S4JdkServer.java"

# The same JVM flags for every server: a fixed 1 GB heap, G1, direct memory above the payload (the payload itself is a
# global arena's segment, outside the direct-memory limit).
SERVER_FLAGS=(-Xms1g -Xmx1g -XX:+UseG1GC -XX:MaxDirectMemorySize=1g)
CLIENT_FLAGS=(-Xms512m -Xmx512m -XX:+UseG1GC)
echo "# server JVM flags: ${SERVER_FLAGS[*]}; client JVM flags: ${CLIENT_FLAGS[*]}"

CONFIGS="jdk jdk-stall jdk-fixed jetty jetty-1m jetty-async"
for c in $CONFIGS; do
  case "$c" in
    jdk*) main=com.legend.server.S4JdkServer ;;
    *) main=s4.S4JettyServer ;;
  esac
  "$JAVA_HOME/bin/java" "${SERVER_FLAGS[@]}" -cp "$WORK/classes:$CP" "$main" "$c" "$WORK/$c.port" \
    > "$WORK/$c.log" 2>&1 &
  PIDS+=($!)
done
ARGS=()
for c in $CONFIGS; do
  for _ in $(seq 1 600); do
    [ -f "$WORK/$c.port" ] && break
    sleep 0.1
  done
  [ -f "$WORK/$c.port" ] || { echo "server $c did not start:"; cat "$WORK/$c.log"; exit 1; } >&2
  ARGS+=("$c:$(cat "$WORK/$c.port")")
done

"$JAVA_HOME/bin/java" "${CLIENT_FLAGS[@]}" -cp "$WORK/classes" s4.S4Client "$REPS" "${ARGS[@]}"

echo "# what else was running at the end (ps -Ao pcpu,comm -r | head):"
ps -Ao pcpu,comm -r | awk 'NR <= 10' | sed 's/^/#   /'
