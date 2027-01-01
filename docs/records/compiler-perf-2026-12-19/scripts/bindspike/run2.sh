#!/bin/bash
# SCRATCH: the extended binder (signatures; joins', filters', views' columns) and today's split, alternating
# env.sh as in run.sh (S, M, JAVA25)
source /tmp/claude-0/s/480092740195/scratchpad/env.sh
cd $S/bindspike
for p in 1 2 3 4; do
  echo "=== process $p: binder"
  $JAVA25 -Xmx6g -cp classes:$S/builds/main6/jvm.jar bindspike.BindSpike bind $M/all.pmcd.json 20 60 2>&1 | tail -6
  echo "=== process $p: today, split"
  $JAVA25 -Xmx6g -cp classes:$S/builds/main6/jvm.jar bindspike.BindSpike today $M/all.pmcd.json 20 60 2>&1 | tail -14
done
