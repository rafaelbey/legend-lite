#!/bin/bash
# SCRATCH: four alternating processes of today's phases (NormBench, main6), the binder, and today's split
# env.sh sets S (a scratch folder: builds/main6/jvm.jar from the scratch targets, this folder as S/bindspike), M (the
# folder of the model, all.pmcd.json) and JAVA25 (the build's JDK)
source /tmp/claude-0/s/480092740195/scratchpad/env.sh
cd $S/bindspike
for p in 1 2 3 4; do
  echo "=== process $p: NormBench phases (main6), 80 reps, the warm half's mean"
  $JAVA25 -Xmx6g -cp $S/builds/main6/jvm.jar normbench.NormBench phases $M/all.pure $M/all.pmcd.json $M/rel-lambda.json x 80 2>&1 | tail -10
  echo "=== process $p: binder"
  $JAVA25 -Xmx6g -cp classes:$S/builds/main6/jvm.jar bindspike.BindSpike bind $M/all.pmcd.json 20 60 2>&1 | tail -6
  echo "=== process $p: today, split"
  $JAVA25 -Xmx6g -cp classes:$S/builds/main6/jvm.jar bindspike.BindSpike today $M/all.pmcd.json 20 60 2>&1 | tail -14
done
