#!/usr/bin/env bash
# P13 vivo V2507A evidence helper. The benchmark app uses com.infoset.app.benchmark and does not
# replace the user's installed com.infoset.app package.
set -Eeuo pipefail
trap 'echo "P13 vivo helper failed at line $LINENO" >&2' ERR

serial="${ANDROID_SERIAL:-}"
adb_cmd=(adb)
if [[ -n "$serial" ]]; then adb_cmd+=( -s "$serial" ); fi
ADB=("${adb_cmd[@]}")
PACKAGE=com.infoset.app
BENCH_PACKAGE=com.infoset.app.benchmark
OUT="${P13_OUT:-p13-vivo-artifacts}"
mkdir -p "$OUT"

adbsh() { "${ADB[@]}" shell "$@"; }

package_identity() {
    adbsh dumpsys package "$PACKAGE" | tr -d '\r' |
        grep -E 'versionCode=|versionName=|firstInstallTime=|lastUpdateTime=' || true
}

device_snapshot() {
    {
        echo "timestamp_utc=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
        echo "serial=$("${ADB[@]}" get-serialno)"
        echo "model=$(adbsh getprop ro.product.model | tr -d '\r')"
        echo "device=$(adbsh getprop ro.product.device | tr -d '\r')"
        echo "soc_manufacturer=$(adbsh getprop ro.soc.manufacturer | tr -d '\r')"
        echo "soc_model=$(adbsh getprop ro.soc.model | tr -d '\r')"
        echo "android=$(adbsh getprop ro.build.version.release | tr -d '\r')"
        echo "sdk=$(adbsh getprop ro.build.version.sdk | tr -d '\r')"
        echo "build=$(adbsh getprop ro.build.display.id | tr -d '\r')"
        echo "fingerprint=$(adbsh getprop ro.build.fingerprint | tr -d '\r')"
        echo "abis=$(adbsh getprop ro.product.cpu.abilist | tr -d '\r')"
        echo "power_saver=$(adbsh cmd power get-mode 2>/dev/null | tr -d '\r' || echo unknown)"
        echo "--- package ---"
        package_identity
        echo "--- display ---"
        adbsh dumpsys display | grep -E -m 8 'DisplayMode|mMode|refreshRate|fps' || true
        echo "--- thermal ---"
        adbsh dumpsys thermalservice | head -120 || true
    } | tee "$OUT/device-snapshot.txt"
}

run_benchmark() {
    local method=$1 label=$2 timeout_seconds=${3:-900}
    local dest="$OUT/$label"
    mkdir -p "$dest"
    local before after
    before=$(package_identity)
    timeout "$timeout_seconds" ./gradlew :app:baselineprofile:connectedBenchmarkReleaseAndroidTest         "-Pandroid.testInstrumentationRunnerArguments.class=me.rerere.baselineprofile.MemoryUniverseBenchmark#$method"         | tee "$dest/gradle.txt"
    after=$(package_identity)
    [[ "$before" == "$after" ]] || {
        echo "Production package identity changed while running isolated benchmark package" >&2
        diff -u <(printf '%s\n' "$before") <(printf '%s\n' "$after") || true
        exit 1
    }
    if [[ -d app/baselineprofile/build/outputs/androidTest-results/connected ]]; then
        cp -R app/baselineprofile/build/outputs/androidTest-results/connected "$dest/androidTest-results"
    fi
    if [[ -d app/baselineprofile/build/reports/androidTests/connected ]]; then
        cp -R app/baselineprofile/build/reports/androidTests/connected "$dest/androidTest-report"
    fi
    "${ADB[@]}" logcat -d -s P13CpuPerf:I P10ArchivePerf:I P12EventPerf:I > "$dest/perf-logcat.txt" || true
}

frame_suite() {
    run_benchmark newSky100Atoms frame-100
    run_benchmark newSky1000Atoms frame-1000
    run_benchmark newSky5000Atoms frame-5000
}
cpu_suite() {
    run_benchmark p13CpuMetrics100Atoms cpu-100
    run_benchmark p13CpuMetrics1000Atoms cpu-1000
    run_benchmark p13CpuMetrics5000Atoms cpu-5000 1200
}
archive_suite() {
    run_benchmark p10Archive5000Atoms archive-5000
}
event_suite() {
    run_benchmark p12EventStatic1000Atoms event-static-1000
    run_benchmark p12EventStatic5000Atoms event-static-5000
    run_benchmark p12EventAnimation1000Atoms event-animation-1000
    run_benchmark p12EventAnimation5000Atoms event-animation-5000
}

case "${1:-help}" in
    snapshot) device_snapshot ;;
    frame) frame_suite ;;
    cpu) cpu_suite ;;
    archive) archive_suite ;;
    events) event_suite ;;
    all-benchmarks)
        device_snapshot
        frame_suite
        cpu_suite
        archive_suite
        event_suite
        ;;
    idle-start)
        "${ADB[@]}" shell dumpsys batterystats --reset
        adbsh dumpsys thermalservice > "$OUT/idle-thermal-start.txt"
        date -u +%Y-%m-%dT%H:%M:%SZ > "$OUT/idle-start.txt"
        ;;
    idle-end)
        date -u +%Y-%m-%dT%H:%M:%SZ > "$OUT/idle-end.txt"
        adbsh dumpsys thermalservice > "$OUT/idle-thermal-end.txt"
        "${ADB[@]}" shell dumpsys batterystats "$PACKAGE" > "$OUT/idle-batterystats.txt" || true
        ;;
    active-start)
        "${ADB[@]}" shell dumpsys batterystats --reset
        adbsh dumpsys thermalservice > "$OUT/active-thermal-start.txt"
        date -u +%Y-%m-%dT%H:%M:%SZ > "$OUT/active-start.txt"
        ;;
    active-end)
        date -u +%Y-%m-%dT%H:%M:%SZ > "$OUT/active-end.txt"
        adbsh dumpsys thermalservice > "$OUT/active-thermal-end.txt"
        "${ADB[@]}" shell dumpsys batterystats "$PACKAGE" > "$OUT/active-batterystats.txt" || true
        ;;
    power-saver-on) adbsh cmd power set-mode 1 ;;
    power-saver-off) adbsh cmd power set-mode 0 ;;
    thermal) adbsh dumpsys thermalservice | tee "$OUT/thermal.txt" ;;
    package) package_identity | tee "$OUT/package.txt" ;;
    help|*)
        cat <<'EOF'
Usage: scripts/run-p13-vivo.sh <command>
  snapshot        device/package/display/power/thermal metadata
  frame           F2: 100/1000/5000 V2 macrobenchmarks
  cpu             F5: SceneBuilder + Analyzer 100/1000/5000
  archive         P10: 5000-Atom Archive/search benchmark
  events          P12: static/animated 1000/5000 event-heavy benchmarks
  all-benchmarks  snapshot + frame + cpu + archive + events
  idle-start/end  F6 five-minute idle evidence markers
  active-start/end F6 five-minute interaction evidence markers
  power-saver-on/off
  thermal
  package
Set ANDROID_SERIAL when multiple adb devices are connected.
Set P13_OUT to change the evidence directory.
EOF
        ;;
esac
