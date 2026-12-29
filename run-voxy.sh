#!/bin/sh
# ./run-voxy.sh "none;Pack.zip" [seconds]: run-test.sh's WORLD=ftf with Neo-Voxy in our place (WAIT: seconds before the pictures).
# Its jar is in the test's mods folder for that run only.
cd "$(dirname "$0")" || exit 1
JAR=neo-voxy-0.5.1-beta.1-mc1.21.1-neoforge.jar
MODS=versions/1.21.1/neoforge/run/mods
cp "${VOXY:-../wgaccel/libs}/$JAR" "$MODS/" || exit 1
trap 'rm -f "$MODS/$JAR"' EXIT
WORLD=ftf LABEL="${LABEL:--voxy}" WAIT="${WAIT:-60}" ./run-test.sh "$1" "${2:-110}"
grep -hE "WGA Voxy LOD generator.*(horizon|rings|all|done|running)" versions/1.21.1/neoforge/run/logs/latest.log | cut -c1-420 | tail -4
