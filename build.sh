#!/bin/bash
set -e
cd "$(dirname "$0")"
rm -rf bin && mkdir -p bin
javac --release 11 -d bin src/imsfu/*.java
printf 'Main-Class: imsfu.Main\n' > manifest.txt
jar cfm imsfu.jar manifest.txt -C bin .
rm -f manifest.txt
echo "built imsfu.jar"
