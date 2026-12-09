#!/usr/bin/env bash
# Run 6 of spike S6 (2026-12-09, 15:26-15:36 EST): Linux arm64, in a container under Docker Desktop on the Mac that ran
# runs 1-5, over the same home link. The harness ran unmodified at f9e5cd125d (spikes/arrow-p1/s6, unpacked from that
# commit with `git archive f9e5cd125d spikes/arrow-p1/s6 | tar -x -C <src>`). The image:
#   eclipse-temurin:25-jdk, linux/arm64, eclipse-temurin@sha256:52caa0722fa695e3a66e032aaae9d3aac46662fdb8b63dfa81456050226eed75
# Started with (the credentials' directory mounted read-only at the same path, so the properties file's key path holds):
#   docker run -d --init --name s6-linux-arm64 --platform linux/arm64 \
#     -v <src>:/src:ro -v <this file>:/inside.sh:ro -v <out>:/out \
#     -v ~/.legendlite:~/.legendlite:ro -e LEGENDLITE_PCT_CLOUD_PROPERTIES=~/.legendlite/cloud-pct.properties \
#     eclipse-temurin:25-jdk bash /inside.sh
# (~ is the host's home directory, written out in full on the command line.) Its outputs are run6-machine.txt and
# run6-linux-arm64.txt; /out/status.txt read "S6 end 2026-12-09T20:36:23Z exit 0".
# S6 on Linux arm64, inside an eclipse-temurin:25-jdk container (Ubuntu) under Docker Desktop on the Mac.
# /src holds spikes/arrow-p1/s6 at f9e5cd125d (read-only), /out the logs. Measure only.
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq >/dev/null
apt-get install -y -qq --no-install-recommends python3 unzip curl procps ca-certificates >/dev/null
WHL=adbc_driver_snowflake-1.11.0-py3-none-manylinux2014_aarch64.manylinux_2_17_aarch64.manylinux_2_28_aarch64.whl
mkdir -p /dl
{
  echo "== date (UTC)"; date -u
  echo "== uname -a"; uname -a
  echo "== nproc"; nproc
  echo "== free -m"; free -m
  echo "== /etc/os-release"; cat /etc/os-release
  echo "== java -version"; java -version 2>&1
  echo "== glibc"; ldd --version | head -1
  echo "== link: the driver's wheel from PyPI (bytes, seconds, bytes per second)"
  URL=$(curl -fsS https://pypi.org/pypi/adbc-driver-snowflake/1.11.0/json | python3 -I -c "
import json, sys
print([u['url'] for u in json.load(sys.stdin)['urls'] if u['filename'] == '$WHL'][0])")
  curl -fsSL -o "/dl/$WHL" -w 'bytes=%{size_download} seconds=%{time_total} bytes_per_s=%{speed_download}\n' "$URL"
} > /out/machine.txt 2>&1
echo "S6 start $(date -u +%FT%TZ)" > /out/status.txt
rc=0
S6_WHEEL="/dl/$WHL" S6_ROUNDS=3 S6_CYCLES=12 S6_WORK=/work /src/spikes/arrow-p1/s6/run.sh > /out/s6-linux-arm64.txt 2>&1 || rc=$?
echo "S6 end $(date -u +%FT%TZ) exit $rc" >> /out/status.txt
exit $rc
