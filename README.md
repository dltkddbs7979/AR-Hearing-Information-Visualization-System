# KoreanLipSyncAR — 실험용 Android Studio 프로젝트

**상태: 부분 구현 / Android 전체 빌드 및 S24 테스트 미검증 / 범용 한국어 VSR 미확보.**
기존 AR-Hearing-Information-Visualization-System-main 원본 Kotlin/Compose 앱의 한국어 STT 및 UI를 유지하고 소리 방향 추정을 입술 기반 후보 추정 + 제한 문장 모델 확인으로 교체한 별도 프로젝트다. 기존 앱을 덮어쓰지 않는다.

## 1. 우선 실행 (모델 없이도 STT)
1. ZIP 압축 해제 후 `KoreanLipSyncAR` 폴더를 `~/AndroidProjects`에 둔다. 폴더 이름이 다르면 실제 경로를 사용한다.
2. Android Studio → Open → `settings.gradle.kts`가 있는 폴더를 열고 Trust Project를 누른다. 이전 프로젝트 폴더를 열지 않는다.
3. Gradle JVM은 JDK 17 또는 21, Gradle 8.11.1, AGP 8.10.1, SDK 36을 유지한다. Kotlin 2.0.21, 기존 Compose/Hilt/KSP 버전 유지. `.idea`, `local.properties` 및 개인 경로를 제외했다. 최초 빌드 시 인터넷 필요.
4. Gradle 동기화 후 S24의 USB 디버깅을 켜고 USB-C 데이터 케이블로 연결한다. USB 디버깅 허용 후 장치를 선택하고 Run(app)을 누른다.
5. 앱에서 카메라/마이크 권한 허용 → 대화 시작. 초기에는 화면 하단 실시간 자막이 정상이다. 모델이 없으면 한국어 문장 검증을 완료할 수 없다.
6. **설정 → 검증 전 화자 추정 자막 표시**를 켜면 입술 움직임/음량 시간 비교 기반 후보가 얼굴 옆에 표시된다. 해당 자막에 '화자 추정'이라고 명시된다. 이는 한국어 문장 검증이 아니다. 디버그를 켜 FPS, 추정 점수, 처리시간을 확인한다.

최초 빌드에서 공식 MediaPipe Face Landmarker 모델(3,758,596 bytes)을 자동 다운로드한다. 실패하면 터미널에서 `bash tools/fetch_model.sh` 후 다시 빌드한다.

## 2. 실제 한국어 모델 실험 (제한 117문장)

범용 한국어 영상 전용 VSR 가중치는 확보하지 못했다. 공개 117문장 분류 모델은 별도 설치 가능하도록 연결했다. 정해진 라벨 문장에 대해서만 실험적 일치 확인을 수행하며 자유 대화는 미검증으로 유지한다. 이 모델의 실제 다운로드/변환/실기기 추론은 이 제작 환경에서 검증하지 못했다.

Mac의 프로젝트 폴더 터미널에서 Python 3.11 또는 3.12 사용:

```bash
python3 -m venv .venv-model
source .venv-model/bin/activate
python -m pip install -r scripts/requirements-model.txt
python scripts/prepare_korean117.py
```

스크립트는 Hugging Face의 원본 가중치/라벨을 고정 revision으로 다운로드하고 `weights_only=True` 및 strict state_dict 로딩, ONNX 구조 검사, 합성 입력 PyTorch/ONNX 출력 비교를 거쳐 `app/src/main/assets/korean117.onnx`와 `korean117.labels.txt`를 생성한다. 모델 메타데이터/해시는 `models/korean117_manifest.json`에 저장한다. 실제 영상 정확도는 별도 평가 필요.

라벨 파일이 pickle 기반이라 자동 로딩이 거부되면, 원본 라벨을 신뢰할 수 있는 격리 환경에서 순서를 보존해 UTF-8 텍스트로 변환한 뒤 `python scripts/prepare_korean117.py --labels-txt /path/to/labels.txt`를 사용한다. 라벨 순서를 임의로 만들지 말 것.

모델 설치 후 Android Studio에서 **다시 Run**. 앱의 '117문장 모델 준비됨 · 실험' 안내를 확인한다. `korean117.labels.txt`에서 실제 지원 문장을 골라 두 사람이 번갈아 말한다. 117개에 없는 문장은 내용 검증하지 않는다. 최종 STT 문장, 발화 종료 시각, 충분한 영상, 경쟁 후보 점수와 실제 ONNX 추론 결과를 모두 사용한다. 한국어 문장 검증을 기다리는 동안 STT는 독립적으로 계속 동작한다. 모델이 무거워 지연이 생기거나 새 문장이 시작되면 이전 결과를 폐기한다.

## 3. 구조와 속도

- 기존 SpeechRecognitionRepositoryImpl: 인식 설정/재시작/텍스트 생성 유지. BEGIN/RMS/END read-only cue만 추가. 정확한 diff는 `tools/STT_changes.diff`.
- 기존 자막 UI: 부분 결과 즉시 반영, 최종 결과 같은 speechId로 갱신. 화면 하단 자막은 화자 판단과 독립적.
- MediaPipe Face Landmarker VIDEO 모드 및 기존 Hungarian/IoU tracker. 최대 5명 요청(실제 처리율 미측정). 얼굴 인식은 개인 신원 확인이 아닌 일시적 track ID 부여.
- VisualSpeakerMatcher: 입술 비율 시계열 + RMS 시간 상관(가능한 경우), 후보 점수. 한국어 판독 아님.
- KoreanLipVerifier: 5초 이내 얼굴별 RGB mouth crop 메모리 버퍼, 30프레임 시간 정렬, 최대 2개 유력 후보, ONNX CPU 추론 분리, 점수/마진/라벨 검사, 최신 결과만 반영. 실제 음성을 추가로 녹음하지 않는다.
- 원본 AudioRecord 방향 수집 구현은 컴파일 소스에서 제거; 참고용으로 docs/legacy에 보관. 순수 GCC-PHAT 코드/기존 시험은 역사적 비교를 위해 남겼으나 앱에서 호출하지 않는다.
- 얼굴이 사라지면 기존 자막은 하단으로 돌아가며 영상은 저장/전송하지 않는다. 원본 STT가 네트워크 인식을 사용할 수 있음.

## 4. 검사 및 측정

`bash tools/test_core.sh` (Kotlin CLI 설치 시) → 핵심 합성 테스트. `bash gradlew :app:testDebugUnitTest :app:assembleDebug` → Android 빌드 환경 필요. `adb logcat -s KLS_METRIC:D > logcat.txt`로 디버그 숫자 로그 수집 후 `python3 scripts/metrics_csv.py logcat.txt metrics.csv`.

테스트 로그: `tools/TEST_RESULTS.txt`, `tools/ANDROID_BUILD_LOG.txt`.
측정값 `callback_to_state_ms`는 STT 콜백부터 UI state 발행까지이며 실제 화면 렌더링/발화부터 인식까지의 지연이 아니다. `inference_ms`는 초기 로드 포함 모델 추론 시간. FPS는 얼굴 분석 처리율. 모델 및 S24 성능은 실제 측정 전 수치를 주장하지 않는다.

## 5. 한계

- 범용 한국어 립리딩 미구현. 117문장 모델 추론 연결 코드는 있으나 실제 가중치 설치 및 변환/추론은 미검증이다.
- 제한 문장 모델은 학습된 문장만 분류하므로 유사 입 모양, 무음 흉내, 화면 밖 화자, 겹친 발화 등에서 틀릴 수 있다. '문장 일치 · 실험'은 확정적 신원/발화 증명이 아니다.
- 모델 학습 전처리와 모바일의 자동 mouth crop/시계열 resampling 차이를 검증해야 한다. 얼굴 위치/미러링/기기별 FPS도 현장 확인 필요.
- 실기기 전체 빌드, 의존성, 모델 다운로드가 검증되지 않았으므로 완성품 또는 성능 보장으로 보지 않는다.
- 기본은 엄격 모드이며 모델 검증 전에는 하단 자막. 후보 표시는 사용자가 별도로 활성화한다.

자세한 연구/테스트/문제 해결: `docs/`.
