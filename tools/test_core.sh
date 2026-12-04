#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
p=app/src/main/java/com/example/augmented_reality
out=$(mktemp -d); trap 'rm -rf "$out"' EXIT
kotlinc "$p/domain/model/Models.kt" "$p/core/util/Hungarian.kt" "$p/core/vision/FaceTracker.kt" "$p/core/vision/VisualSpeakerMatcher.kt" "$p/core/vision/KoreanContentMatch.kt" "$p/core/matching/SubtitlePresenter.kt" "$p/core/matching/SubtitleLayout.kt" tools/VisualMatcherSmoke.kt tools/KoreanMatcherSmoke.kt tools/MultiCaptionSmoke.kt -d "$out/test.jar"
kotlin -classpath "$out/test.jar" VisualMatcherSmokeKt
kotlin -classpath "$out/test.jar" KoreanMatcherSmokeKt

kotlin -classpath "$out/test.jar" MultiCaptionSmokeKt
