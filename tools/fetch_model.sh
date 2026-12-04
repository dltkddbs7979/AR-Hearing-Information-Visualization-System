#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p app/src/main/assets
file=app/src/main/assets/face_landmarker.task
curl --fail --location --retry 2 'https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task' -o "$file.part"
[ "$(wc -c < "$file.part" | tr -d ' ')" = 3758596 ] || { echo 'Model size mismatch'; exit 1; }
mv "$file.part" "$file"
