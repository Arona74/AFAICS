#!/bin/sh
# ./run-test.sh "none;ComplementaryUnbound_r5.10.1.zip" [seconds]: pictures of the test land with each pack, in
# versions/1.21.1/neoforge/run/afaics-test. OFF=1 before it: without our land; FPS=260: no limit;
# SOFT=false: blocks keep their look at any distance; SCENES=78: only these scenes.
# COMPARE=kinds (as first made) or exact: only maps and numbers of the surface against the real blocks, in afaics-test/compare.
# HALVES=false: no large blocks between them and the surface; ZOOM=1: only the zoomed pictures, then the end.
# NEAR=false: the surface without the blocks near by.
# WORLD=ftf: real land in a FreeTerraForged world at 1440p, with numbers (LandTest; WAIT, LABEL: for another mod's land).
# MC=26.1.2: that version's game (Fabric; run folder versions/26.1.2/fabric/run) instead of 1.21.1's (NeoForge).
# LOADER=fabric: Fabric's game for 1.21.1, with the finished jar (run folder versions/1.21.1/fabric/run).
# MC=26.1.2 LOADER=neoforge: NeoForge's for 26.1.2 (run folder versions/26.1.2/neoforge/run).
# RUN=run-conquest: another game folder beside run/, with other mods.
# QUALITY=low (medium, high, ultra): the far land's; kept in the settings file.
# SMALLEST=1.6: pixels between the fine surface's points at least; 0.1: as many as there are.
# TOGETHER=0: slow tiles strictly by distance, not in bands of 4 tiles around the player.
# DISTANCE=24: the game's own render distance (12).
# GRASS=300,0: only the ground around that place, as the game draws it and as we do.
# BORDER=300,0: the edge of the game's chunks from there, without and with real grass past it, and the cost.
# MEADOW=0: no real grass past the game's chunks (blocks, 128).
# KEEP=false: the far surface is made anew; CHECKED=true: every tile kept is read back and compared; LANDVERSION=2: as if the land's mod had changed.
# WORLD=setup: one of the game's own worlds (or SAVE=name): windows of other sizes, Nether and End, packs, textures, settings and
# back in, with any mods there are (RUN=run-bare: none). EXPLORE=true: only flies around, to have chunks saved. REMOTE=true: as on a server;
# ZOOM=1 with it: only haze and curve from high above, and Sodium's page.
# RELOADS=true with it: loads the textures six times while land is made (delete the world's afaics folder first).
# SKIP=end,pack-end with it: leaves these steps out.
# SERVER=localhost:25599: joins that one and only looks.
# HUD=true with WORLD=ftf: only pictures of the lines in the corner while the land is made.
# AT=x,y,z,yaw,pitch with HUD=true: from there.
# LIMIT=60: the pictures after that many seconds however much land is missing.
# Refuses to run beside another game. Stops at the first crash. Only ever stops the game it started itself.
export JAVA_HOME="${JAVA_HOME_21:-/c/Program Files/Eclipse Adoptium/jdk-21.0.13.9-hotspot}"
cd "$(dirname "$0")" || exit 1
MC=${MC:-1.21.1}
PART=${LOADER:-$([ "$MC" = 26.1.2 ] && echo fabric || echo neoforge)}
TASK=runClient; [ "$MC$PART" = 1.21.1fabric ] && TASK=prodClient
L=versions/$MC/$PART/${RUN:-run}/logs/latest.log
if powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"Name='javaw.exe' or Name='java.exe'\" | Where-Object { \$_.CommandLine -like '*net.minecraft.client.main.Main*' -or \$_.CommandLine -like '*PrismLauncher*' -or \$_.CommandLine -like '*dli.config*' -or \$_.CommandLine -like '*KnotClient*' } | ForEach-Object { 'open' }" | grep -q open; then
  echo "another game is open: not started"; exit 1
fi
rm -f "$L" run-test.log
# Without a sound.
O=versions/$MC/$PART/${RUN:-run}/options.txt
if grep -q '^soundCategory_master:' "$O" 2>/dev/null; then sed -i 's/^soundCategory_master:.*/soundCategory_master:0.0/' "$O"; else mkdir -p "$(dirname "$O")"; echo 'soundCategory_master:0.0' >> "$O"; fi
./gradlew -Pmc=$MC ${RUN:+-Prun=$RUN} :$MC:$PART:$TASK "-Ptest=$1" ${OFF:+-Poff} ${FPS:+-Pfps=$FPS} ${SOFT:+-Psoft=$SOFT} ${SCENES:+-Pscenes=$SCENES} ${WORLD:+-Pworld=$WORLD -Pwidth=2560 -Pheight=1440} ${LABEL:+-Plabel=$LABEL} ${WAIT:+-Pwait=$WAIT} ${LIMIT:+-Plimit=$LIMIT} ${SHADE:+-Pshade=$SHADE} ${GRASS:+-Pgrass=$GRASS} ${BORDER:+-Pborder=$BORDER} ${MEADOW:+-Pmeadow=$MEADOW} ${DISTANCE:+-Pdistance=$DISTANCE} ${QUALITY:+-Pquality=$QUALITY} ${SMALLEST:+-Psmallest=$SMALLEST} ${TOGETHER:+-Ptogether=$TOGETHER} ${THREADS:+-Pthreads=$THREADS} ${NEAR:+-Pnear=$NEAR} ${HALVES:+-Phalves=$HALVES} ${ZOOM:+-Pzoom=$ZOOM} ${KEEP:+-Pkeep=$KEEP} ${LANDVERSION:+-Plandversion=$LANDVERSION} ${SAVE:+-Psave=$SAVE} ${SERVER:+-Pserver=$SERVER} ${SKIP:+-Pskip=$SKIP} ${REMOTE:+-Premote=$REMOTE} ${EXPLORE:+-Pexplore=$EXPLORE} ${RELOADS:+-Preloads=$RELOADS} ${CHECKED:+-Pchecked=$CHECKED} ${COMPARE:+-Pcompare=$COMPARE} ${HUD:+-Phud=$HUD} ${AT:+-Pat=$AT} "-Porg.gradle.java.installations.auto-detect=false" \
  "-Porg.gradle.java.installations.paths=C:\\Program Files\\Eclipse Adoptium\\jdk-21.0.13.9-hotspot,C:\\Program Files\\Eclipse Adoptium\\jdk-25.0.5.8-hotspot" > run-test.log 2>&1 &
G=$!
END=$(( $(date +%s) + ${2:-110} ))
while kill -0 $G 2>/dev/null; do
  sleep 1
  if [ "$(date +%s)" -ge "$END" ] || grep -qE 'Exception in thread "main"|Crash report saved|ModLoadingException|Failed to start|This crash report has been saved|far land could not be made|could not be made; more' run-test.log; then
    echo "stopping the test game"; sleep 1
    powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Where-Object { \$_.CommandLine -like '*dli.config=*GITHUB*afaics*' -or \$_.CommandLine -like '*-Dafaics.world=*KnotClient*' } | ForEach-Object { Stop-Process -Id \$_.ProcessId -Force }"
    break
  fi
done
wait $G; echo "exit $?"
grep -hE 'AFAICS|TEST|WGA makes|INFO\]: ' "$L" 2>/dev/null | grep -E 'AFAICS/?[])]|WGA makes|INFO\]: (TEST|Far land|Near land|All far land|Only )' | cut -c1-600 | head -80
grep -hnE 'ERROR|FATAL|InjectionError|Exception|error:|FAILED|went wrong|could not be' "$L" run-test.log 2>/dev/null | grep -viE 'realms|yggdrasil|authlib|Error loading class|refmap|REFMAP' | cut -c1-300 | sort -u | head -25
