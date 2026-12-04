#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p app/src/main/assets
file=app/src/main/assets/blaze_face_full_range_sparse.tflite
valid_model() { [ -s "$1" ] && [ "$(dd if="$1" bs=1 skip=4 count=4 2>/dev/null)" = TFL3 ]; }
if valid_model "$file"; then echo "Full-range model already installed: $file"; exit 0; fi
trap 'rm -f "$file.part"' EXIT
curl --fail --location --retry 2 --connect-timeout 20 --max-time 180 'https://huggingface.co/litert-community/MediaPipe-FaceDetector-BlazeFace-Full-Range-Sparse/resolve/main/blaze_face_full_range_sparse.tflite' -o "$file.part"
valid_model "$file.part" || { echo 'Not a valid TFLite header'; exit 1; }
mv "$file.part" "$file"
echo "Full-range model saved: $file"
