#!/bin/sh
# Builds the jar (extra arguments go to Gradle).
export JAVA_HOME="${JAVA_HOME_21:-/c/Program Files/Eclipse Adoptium/jdk-21.0.13.9-hotspot}"
cd "$(dirname "$0")" && ./gradlew build "-Porg.gradle.java.installations.auto-detect=false" \
  "-Porg.gradle.java.installations.paths=C:\\Program Files\\Eclipse Adoptium\\jdk-21.0.13.9-hotspot,C:\\Program Files\\Eclipse Adoptium\\jdk-25.0.5.8-hotspot" "$@" 2>&1 | grep -E "error:|warning: \[|\^|BUILD|symbol|location" 
