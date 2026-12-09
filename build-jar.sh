#!/bin/sh
# Builds the BotBrain jar on your own computer. Needs Java 25 and Gradle 9.6 installed
# (or use the GitHub method in HOW_TO_MAKE_THE_JAR.md).
cd "$(dirname "$0")" || exit 1
command -v java >/dev/null 2>&1 || { echo "Java was not found. Install Java 25 first."; exit 1; }
command -v gradle >/dev/null 2>&1 || { echo "Gradle was not found. Install Gradle 9.6 first, or use the GitHub method in HOW_TO_MAKE_THE_JAR.md."; exit 1; }
echo "Using:"; java -version 2>&1 | head -1
gradle build || { echo; echo "The build failed. Copy the error text above and send it to me."; exit 1; }
mkdir -p jar-output
cp build/libs/*.jar jar-output/
echo
echo "Done! Your jar is in the jar-output folder:"
ls jar-output
