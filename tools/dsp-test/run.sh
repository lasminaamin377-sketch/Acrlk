#!/usr/bin/env bash
# Uji perilaku DSP + rantai di JVM (tanpa Android). Butuh kotlinc di PATH.
set -euo pipefail
A="$(cd "$(dirname "$0")/../../app/src/main/java/com/acor/audio" && pwd)"
kotlinc "$A/Dsp.kt" "$A/DspUnits.kt" "$A/ChainState.kt" "$(dirname "$0")/Test.kt" -include-runtime -d /tmp/acor-dsp-test.jar
java -jar /tmp/acor-dsp-test.jar
