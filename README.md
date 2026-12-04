# 실시간 음성 방향 추정 기반 AR 청각 정보 시각화 시스템

Real-time Audio Direction Estimation Based AR Hearing Information Visualization System

청각장애인·난청 사용자가 여러 사람과 대화할 때, 인식한 한국어 문장과 말하는 사람의 화면 위치를 함께 보게 하는 Android 앱이다. 제안서의 기본 구현은 ARCore 월드 앵커가 아니라 CameraX 위의 2D 카메라 좌표 정합이다.

## 프로젝트 목적

그룹 대화에서 자막만 있으면 문장은 보여도 누가 말했는지 놓칠 수 있다. 이 앱은 다음 세 흐름을 한 화면에서 맞춘다.

1. 카메라로 얼굴을 추적한다.
2. 한국어 발화를 부분 결과와 최종 결과로 인식한다.
3. 얼굴 위 자막은 입 움직임이 음성 구간과 맞는 트랙에 붙인다. GCC-PHAT 방위각은 분리된 다채널이 있을 때만 따로 계산하고, 자막 위치를 정하는 데 쓰지 않는다.

입 품질이 낮거나 음성과 맞지 않거나 후보가 비슷하면 화자를 확정하지 않고 화면 아래 일반 자막으로 보여 준다.

## 주요 기능

- CameraX 후면 카메라 프리뷰와 `KEEP_ONLY_LATEST` 프레임 분석
- ML Kit Face Detection과 IoU/Hungarian 기반 Track ID 유지
- `ko-KR` SpeechRecognizer, 부분 결과와 최종 결과, 오류 시 제한된 재시작
- AudioRecord로 입력 장치, 소스, 샘플레이트, 채널 수를 로그와 화면에 표시
- 독립된 2채널 이상이고 설정에서 켠 경우에만 GCC-PHAT. 기본값은 꺼져 있다
- ML Kit 입 윤곽과 `SpeechRecognizer` 발화 구간으로 활성 화자를 고른다. 한국어 모델 파일은 넣지 않는다
- 얼굴의 화면 좌표를 가정 화각으로 방위각에 대응
- 가중 점수 매칭. 기준 미달, 동점, 얼굴 없음, 좌표 미준비는 일반 자막
- 일반 자막 / 화자 위치 자막 전환, 글자 크기, 배경 투명도, 디버그 표시
- 카메라·마이크 거부 안내

## 기술 스택

| 항목 | 선택 |
| --- | --- |
| 언어 | Kotlin 2.0.21 |
| UI | Jetpack Compose BOM 2026.06.01, Material 3 |
| 구조 | MVVM, Hilt, StateFlow |
| 카메라 | CameraX 1.4.2 |
| 얼굴 | ML Kit face-detection 16.1.7 |
| 음성 | Android SpeechRecognizer |
| 오디오 | AudioRecord, 자체 GCC-PHAT |
| 비동기 | Kotlin Coroutines |
| 설정 | DataStore Preferences |

AGP 8.10.1, Gradle 8.11.1, compileSdk/targetSdk 36은 기존 프로젝트를 유지했다. minSdk만 36에서 26으로 내렸다. 템플릿의 minSdk 36은 Android 16에서만 설치되어 일반 스마트폰 검증이 불가능하다. Compose BOM 2026.08 이상은 compileSdk 37과 AGP 9가 필요해서 사용하지 않았다. ARCore는 넣지 않았다.

## 시스템 아키텍처

```text
CameraX ImageAnalysis ── ML Kit ── FaceTracker ── FaceTrack
AudioRecord ── 채널 판별 ── GCC-PHAT 또는 Unsupported ── AudioDirection
SpeechRecognizer ── SpeechSegment

세 흐름 ── MatchSpeakerUseCase ── SubtitlePresenter ── Compose Overlay
```

시간 비교는 `SystemClock.elapsedRealtime()` 밀리초로 통일한다. 센서 타임스탬프와 섞지 않는다.

자세한 모듈 경계는 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), 오디오는 [docs/AUDIO_PROCESSING.md](docs/AUDIO_PROCESSING.md), 매칭은 [docs/SPEAKER_MATCHING.md](docs/SPEAKER_MATCHING.md), 검증은 [docs/TEST_PLAN.md](docs/TEST_PLAN.md)에 있다.

## 디렉터리 구조

```text
app/src/main/java/com/example/augmented_reality/
├── MainActivity.kt
├── ArHearingApplication.kt
├── di/
├── domain/model, repository, usecase
├── data/audio, camera, recognition, repository, util
├── core/audio, vision, coordinate, matching, util
└── presentation/home, camera, overlay, settings, navigation, theme
```

`core`는 Android 프레임워크에 의존하지 않아서 JVM 단위 테스트가 가능하다.

## 주요 알고리즘

### GCC-PHAT

두 채널을 DC 제거, 150Hz 고역 통과, Hann 창으로 전처리한 뒤 FFT로 교차 스펙트럼을 만든다. 에너지가 최대 빈의 5% 미만인 빈은 0으로 두고, 나머지만 PHAT로 크기를 1에 맞춘다. 역변환 피크의 지연이 마이크 간격으로 가능한 범위를 넘으면 그 범위 안에서만 탐색한다.

채널 0을 왼쪽, 채널 1을 오른쪽으로 두고, 오른쪽이 늦으면 음수 방위각(왼쪽)이다. 기본 마이크 간격은 0.08m이며 `MicGeometryConfig.geometryTrusted`는 false다. 이 경우 신뢰도에 0.75를 곱하고 화면에 가정값이라고 표시한다. 정확한 기기 방위각이라고 말하지 않는다.

### 화자 매칭

```text
score = 0.55 * 방향 유사도
      + 0.20 * 추적 신뢰도
      + 0.15 * 발화 시간과 얼굴 시각의 일치
      + 0.10 * 트랙이 유지된 정도
```

가중치와 임계값은 `MatchingWeights`에 있다. 채택 점수 0.62 미만, 방향 신뢰도 0.35 미만, 1위와 2위 차이가 0.08 미만이면 특정 얼굴에 붙이지 않는다. 화각이 보정되지 않았으면 방향 신뢰도에 0.85를 한 번 더 곱한다.

### 좌표계

ML Kit 상자는 회전에 맞춘 upright 좌표로 보고, 90°/270°에서는 분석 버퍼의 가로·세로를 바꾼다. 프리뷰는 `FILL_CENTER`라서 같은 비율을 유지한 채 잘린 영역을 반영한다. 화면 중앙이 0°, 왼쪽이 음수, 오른쪽이 양수다. 전면 카메라 폴백은 미리보기가 거울이라 얼굴 방위각 부호를 뒤집는다. 기본 수평 화각 67°는 가정값이다.

## 설치와 실행

Android Studio에서 이 폴더를 열거나 터미널에서 다음을 실행한다.

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

디버그 APK는 `app/build/outputs/apk/debug/app-debug.apk`다. 실행 후 카메라와 마이크를 허용하고 대화 시작을 누른다. 설정에서 자막 모드, 글자 크기, 배경 투명도, 언어, 방향 추정, 디버그를 바꿀 수 있다.

## 권한

- `CAMERA`: 프리뷰와 얼굴 검출
- `RECORD_AUDIO`: 음성 인식과 방향 추정 probe
- `INTERNET`: 온디바이스 인식이 없는 기기의 SpeechRecognizer

둘 중 하나라도 거부되면 대화 화면 대신 허용 방법과 앱 설정 이동을 보여 준다. 카메라나 마이크 하드웨어가 없어도 설치는 된다. 해당 기능만 실패 안내를 보여 준다.

## 실제 테스트 방법

단위 테스트:

```bash
./gradlew :app:testDebugUnitTest
```

이 개발 환경에서 2026-11-16에 24개 테스트를 실행했고 실패는 0개였다. 스마트폰을 연결하지 않아서 CameraX, ML Kit, SpeechRecognizer, AudioRecord의 기기 동작은 확인하지 않았다. 기기에서 볼 시나리오는 [docs/TEST_PLAN.md](docs/TEST_PLAN.md)의 TEST 1~8이다.

## 하드웨어 제약

- 대부분 스마트폰의 `AudioRecord`는 처리된 모노이거나, 스테레오라도 두 채널이 같은 신호다. 그때 GCC-PHAT는 돌리지 않는다. 화자 자막은 그 경우에도 입 움직임과 음성 구간으로 시도한다.
- 마이크 간격과 배열 축은 이 앱이 알 수 없다. 다채널이 열려도 방위각은 가정 간격 0.08m의 참고값이다.
- `SpeechRecognizer`와 `AudioRecord`가 마이크를 동시에 못 여는 기기가 있다. 음성 인식이 `ERROR_AUDIO` 또는 busy를 내면 방향 추정을 끄고 자막과 얼굴 검출은 유지한다.
- SpeechRecognizer 한 개는 겹친 발화를 화자별로 나누지 못한다. 애매하면 일반 자막으로 둔다.
- 온디바이스 인식이 없으면 네트워크 인식이다. 네트워크가 불안정하면 그 상태를 보여주고 재시도한다.
- 3D 월드 앵커와 SpeechCompass 전용 하드웨어는 연결되어 있지 않다. `AudioDirectionEstimator` 구현을 추가하면 이후 장치를 붙일 수 있다.

## 향후 개선

- 기기별 마이크 간격과 카메라 화각 보정
- 방향 추정 전용 다채널 장치 구현체
- 얼굴 상자 정렬을 기기에서 확인하고, 어긋나면 upright 좌표 가정을 수정
- 사용자 연구용 조건 A/B 로그와 반응 시간 기록
- ARCore 월드 앵커는 별도 확장
