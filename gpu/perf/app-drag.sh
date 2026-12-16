#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Start on the guest Home Screen in portrait. Measure deliveries to the app
# and actual presentations separately; neither requires device root.
set -euo pipefail
case ${1:-home} in
    home|widgets) ;;
    *) echo "usage: $0 [home|widgets]" >&2; exit 2 ;;
esac
adb shell -T sh -s "${1:-home}" <<'ANDROID' | LC_ALL=C awk '
# The two snapshots are from the same layer. Exclude timestamps already
# present at the start (or all timestamps if the starting history is missing).
function positive_ns(t) {
    # Empty slots report zero; an unsignalled fence reports INT64_MAX.
    return t ~ /^[0-9]+$/ && t + 0 > 0 && t + 0 < 9223372036854775807
}
$1 == "battery" && $3 ~ /^-?[0-9]+$/ { temp[$2] = $3 }
$1 == "period" && positive_ns($3) { period[$2] = $3 }
$1 == "present" && $2 == "start" && positive_ns($3) {
    before = 1
    if ($3 > cutoff) cutoff = $3
}
$1 == "present" && $2 == "end" && before && positive_ns($3) && $3 > cutoff && !seen[$3]++ {
    # Use unique actual presentation timestamps, not the order of ring entries.
    t = $3
    i = ++presented
    while (i > 1 && times[i-1] > t) { times[i] = times[i-1]; i-- }
    times[i] = t
}
/the display: [0-9]+ frames to the app in/ && $4 ~ /^[0-9]+$/ && $10 ~ /^[0-9]+([.][0-9]+)?$/ && $10 > 0 {
    # Skip the first interval, which may include time before touch.
    if (++intervals == 1) next
    frames += $4
    seconds += $10
    rates = rates sprintf("%s%.1f", rates == "" ? "" : " ", $4 / $10)
}
# --trace-draws names pipelines and dispatches. A buffer time covers all
# of its passes, so count shader occurrences separately from the timing.
/^gpu-host: cb [0-9]+ backboardd: .* ran / {
    line = $0
    while (match(line, /[{[][^]}]*(blur|downsample)[^]}]*[]}]/)) {
        name = substr(line, RSTART + 1, RLENGTH - 2)
        shaders[name]++
        line = substr(line, RSTART + RLENGTH)
    }
}
/the GPU: [0-9]+ backboardd: .* render passes,/ {
    gpu_ms += $12
    completed += $6
    for (i = 2; i < NF; i++) {
        if ($i == "posted") buffers += $(i+1)
        if ($i == "render") passes += $(i-1)
    }
}
/gpu-host: swaps: .*mean wait/ {
    swaps += $3
    wait_ms += $3 * $7
    copy_ms += $3 * $10
}
function conditions(at) {
    printf "Battery temperature at %s: ", at
    if (at in temp) printf "%.1f C\n", temp[at] / 10
    else print "unavailable"
    printf "SurfaceFlinger reported refresh at %s: ", at
    if (at in period) printf "%.2f Hz (%.3f ms)\n", 1e9 / period[at], period[at] / 1e6
    else print "unavailable"
}
END {
    conditions("start")
    conditions("end")
    if (("start" in period) && ("end" in period) && period["start"] != period["end"])
        print "Refresh changed between snapshots; do not treat this as a fixed-refresh run."
    if (intervals >= 3) {
        print rates
        printf "%d frames in %.2f s, %.1f FPS delivered to the app\n", frames, seconds, frames / seconds
    } else print "GPU host delivery rate unavailable (too few log samples)"
    if (presented >= 3) {
        samples = presented - 1
        for (n = 1; n <= samples; n++) {
            gap = (times[n+1] - times[n]) / 1e6
            sum += gap
            # Insertion sort for the percentiles (at most 127 intervals).
            i = n
            while (i > 1 && gaps[i-1] > gap) { gaps[i] = gaps[i-1]; i-- }
            gaps[i] = gap
        }
        median = gaps[int((samples+1)/2)]
        if (samples % 2 == 0) median = (median + gaps[samples/2+1])/2
        printf "SurfaceFlinger last %d gaps: %.1f FPS presented, median %.1f ms, p95 %.1f ms\n", \
            samples, 1000*samples/sum, median, gaps[int((95*samples+99)/100)]
    } else if (!before) print "SurfaceFlinger presentation rate unavailable (no valid starting timestamps)"
    else print "SurfaceFlinger presentation rate unavailable (too few new timestamps)"
    if (buffers) printf "%.1f render passes per compositor buffer\n", passes / buffers
    if (completed) printf "%.2f ms GPU time per completed compositor buffer\n", gpu_ms / completed
    if (swaps) printf "Mean swap wait %.2f ms, copy %.2f ms\n", wait_ms / swaps, copy_ms / swaps
    for (name in shaders) printf "%d pipeline binds: %s\n", shaders[name], name
    if (intervals < 3 && presented < 3) exit 1
}'
set -e
size=$(wm size | awk '/size: [0-9]+x[0-9]+$/ {s=$NF} END {print s}')
w=${size%x*}
h=${size#*x}
[ "$w" -gt 0 ] && [ "$h" -gt "$w" ] || { echo "Expected portrait dimensions" >&2; exit 1; }
log() { run-as dev.idroid.panel "$@" files/gpu-host.log; }
battery() {
    dumpsys battery | awk -v mark="$1" '$1 == "temperature:" {print "battery", mark, $2; exit}'
}
surface() {
    if [ -n "$layer" ]; then
        dumpsys SurfaceFlinger --latency "$layer" | awk -v mark="$1" '
            NR == 1 && NF == 1 { print "period", mark, $1 }
            NF == 3 && $1 ~ /^-?[0-9]+$/ && $2 ~ /^[0-9]+$/ && $3 ~ /^-?[0-9]+$/ {
                print "present", mark, $2
            }'
    fi
}
drag() {
    dumpsys window | grep mCurrentFocus | grep -qE 'dev[.]idroid[.]panel/(dev[.]idroid[.]panel)?[.]MainActivity' ||
        { echo "iDroid lost focus" >&2; exit 1; }
    input swipe "$1" "$y" "$2" "$y" 850
}
left=$((w * 18 / 100))
right=$((w - left))
y=$((h * 58 / 100))
if [ "$1" = widgets ]; then
    tmp=$left
    left=$right
    right=$tmp
fi
layer=$(dumpsys SurfaceFlinger --list | grep -oE 'iDroid panel#[0-9]+' | head -1)
start=$(log stat -c %s 2>/dev/null) || start=
battery start
surface start
for i in 1 2 3 4 5 6; do
    drag "$right" "$left"
    drag "$left" "$right"
done
surface end
case "$start" in
    ''|*[!0-9]*) ;;
    *) log tail -c +$((start + 1)) || : ;;
esac
battery end
ANDROID
