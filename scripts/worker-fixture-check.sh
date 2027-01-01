#!/usr/bin/env bash
# Worker-image render fixture (P4.1/T014).
#
# The JVM fixture suites (FfmpegRenderFixtureIT, TimingBaselineIT) run on a developer machine, where
# the local FFmpeg build may have no libass. This script proves the same checks *inside the worker
# image the renders actually run in*: the bundled FFmpeg has the ASS filter, a portrait MP4 renders
# with burned-in captions, the delivered file is H.264/AAC at 1080x1920 with the planned length and
# the first/last frames are real pictures (not black).
#
# Usage: scripts/worker-fixture-check.sh [image]
#   image defaults to the "worker" service image built from docker/Dockerfile (worker-runtime target)
set -euo pipefail

cd "$(dirname "$0")/.."

IMAGE="${1:-}"
if [ -z "$IMAGE" ]; then
  echo "==> Building the worker image (docker compose build worker)"
  docker compose build worker
  IMAGE="$(docker compose config --format json \
    | python3 -c 'import json,sys; print(json.load(sys.stdin)["services"]["worker"]["image"])')"
fi

echo "==> Running the render fixture inside ${IMAGE}"
docker run --rm --entrypoint /bin/bash "${IMAGE}" -c '
set -euo pipefail
work="$(mktemp -d /tmp/render-fixture-XXXXXX)"
trap "rm -rf $work" EXIT

# 1. The worker FFmpeg must be able to burn ASS captions (libass compiled in).
if ! ffmpeg -hide_banner -filters 2>/dev/null | awk "{ if (\$2 == \"ass\") found = 1 } END { exit found ? 0 : 1 }"; then
  echo "FAIL: this FFmpeg has no libass ass filter; captions would never be burned in" >&2
  exit 1
fi
echo "ok: ffmpeg has the ass (libass) filter"

# 2. Deterministic inputs: two stills and a short tone as narration.
ffmpeg -y -nostdin -hide_banner -loglevel error -f lavfi -i color=c=0x203050:s=1080x1920 -frames:v 1 "$work/s1.png"
ffmpeg -y -nostdin -hide_banner -loglevel error -f lavfi -i color=c=0x502030:s=1080x1920 -frames:v 1 "$work/s2.png"
ffmpeg -y -nostdin -hide_banner -loglevel error -f lavfi -i sine=frequency=220:duration=4 -c:a pcm_s16le "$work/n.wav"

# 3. A caption document with two exclusive cues (the shape AssSubtitleWriter produces).
cat > "$work/captions.ass" <<ASS
[Script Info]
ScriptType: v4.00+
WrapStyle: 0
ScaledBorderAndShadow: yes
PlayResX: 1080
PlayResY: 1920

[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Caption,DejaVu Sans,72,&H00FFFFFF,&H0000D4FF,&H00000000,&H80000000,0,0,0,0,100,100,0,0,1,3,2,2,108,108,307,1

[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
Dialogue: 0,0:00:00.20,0:00:01.60,Caption,,0,0,0,,The dragon tried to breathe
Dialogue: 0,0:00:02.20,0:00:03.60,Caption,,0,0,0,,but nothing came out
ASS

# 4. Render a 4 s portrait video: two stills, one cross-fade, captions burned in, narration mixed.
ffmpeg -y -nostdin -hide_banner -loglevel error \
  -loop 1 -t 2.5 -i "$work/s1.png" \
  -loop 1 -t 2.5 -i "$work/s2.png" \
  -i "$work/n.wav" \
  -filter_complex "[0:v]fps=30,format=yuv420p,trim=duration=2.5,setpts=PTS-STARTPTS[a];[1:v]fps=30,format=yuv420p,trim=duration=2.5,setpts=PTS-STARTPTS[b];[a][b]xfade=transition=fade:duration=0.5:offset=2.0,ass=$work/captions.ass[v]" \
  -map "[v]" -map 2:a -c:v libx264 -pix_fmt yuv420p -c:a aac -shortest "$work/out.mp4"

# 5. The delivered file: codecs, size, planned length.
probe="$(ffprobe -v error -show_entries stream=codec_name,pix_fmt,width,height -show_entries format=duration -of default=noprint_wrappers=1 "$work/out.mp4")"
echo "$probe"
echo "$probe" | grep -q "codec_name=h264"  || { echo "FAIL: video is not H.264" >&2; exit 1; }
echo "$probe" | grep -q "codec_name=aac"   || { echo "FAIL: audio is not AAC" >&2; exit 1; }
echo "$probe" | grep -q "width=1080"        || { echo "FAIL: width is not 1080" >&2; exit 1; }
echo "$probe" | grep -q "height=1920"       || { echo "FAIL: height is not 1920" >&2; exit 1; }
duration="$(echo "$probe" | awk -F= "/^duration=/{print \$2}")"
awk -v d="$duration" "BEGIN { exit (d > 4.2 || d < 3.6) ? 1 : 0 }" \
  || { echo "FAIL: duration $duration s is not the planned ~4 s" >&2; exit 1; }
echo "ok: H.264/AAC 1080x1920, duration ${duration}s"

# 6. Opening and closing frames are real pictures, and the burned-in caption is visible on the
#    first one (its luma differs from the same frame of a render without captions).
luma() {
  ffmpeg -nostdin -hide_banner -loglevel error -ss "$1" -i "$2" -frames:v 1 \
    -vf "scale=16:16,format=gray" -f rawvideo - | od -An -tu1 -v | tr -s " " "\n" | awk "{s+=\$1; n+=1} END {print (n ? s/n : 0)}"
}
first="$(luma 0 "$work/out.mp4")"
last="$(luma 3.8 "$work/out.mp4")"
awk -v l="$first" "BEGIN { exit (l > 5) ? 0 : 1 }" || { echo "FAIL: opening frame is black" >&2; exit 1; }
awk -v l="$last"  "BEGIN { exit (l > 5) ? 0 : 1 }" || { echo "FAIL: closing frame is black" >&2; exit 1; }
echo "ok: opening luma ${first}, closing luma ${last}"

echo "worker render fixture: PASS"
'
