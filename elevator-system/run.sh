#!/usr/bin/env bash
# Compile, run the tests, then run the demo.
set -euo pipefail
cd "$(dirname "$0")"
rm -rf out && mkdir -p out
javac -d out $(find src -name '*.java')
echo "== Tests =="
java -cp out elevator.ElevatorSystemTest
echo
echo "== Demo =="
java -cp out elevator.ElevatorSystem
