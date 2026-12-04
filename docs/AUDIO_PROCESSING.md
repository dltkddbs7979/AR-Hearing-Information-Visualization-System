# 오디오 처리

방향 추정은 스마트폰이 실제로 열어 주는 채널에 따라 켜지거나 꺼진다. 4채널 배열이 있다고 가정하지 않는다. 기본 설정은 꺼져 있고, 꺼져 있으면 `AudioRecord`를 열지 않는다. 화자 자막은 이 방향값 없이 입 움직임과 `SpeechRecognizer` 발화 구간으로 정한다.

음성 활동은 인식기의 `onBeginningOfSpeech`와 `onEndOfSpeech`다. 시각은 `SystemClock.elapsedRealtime()`이다. 부분 결과가 처음 도착한 시각에서 발화 시작을 뺀 값을 디버그의 부분 자막 지연으로 남긴다. API 31 이상에서 `isOnDeviceRecognitionAvailable`이 true일 때만 온디바이스 인식기다. 아니면 플랫폼 인식기이며, 그 경로는 네트워크를 쓸 수 있다. sherpa-onnx 한국어 스트리밍 Zipformer는 넣지 않았다. int8 인코더만 약 121MB이고 배포 아카이브는 360MB대라 앱에 묶지 않는다.

## 장치 확인

`AudioDirectionRepositoryImpl`은 `AudioManager.getDevices(GET_DEVICES_INPUTS)`로 장치 id, 타입, `channelCounts`, `sampleRates`를 로그 태그 `ArHearingAudio`와 홈 화면에 남긴다. 그다음 아래 조합으로 `AudioRecord`를 시도한다.

- 소스: `UNPROCESSED`, `CAMCORDER`, `VOICE_RECOGNITION`, `MIC`
- 샘플레이트: 48000, 그다음 16000
- 채널: 스테레오를 먼저 연다. 샘플이 복사된 경로면 다음 소스와 채널 인덱스 마스크를 계속 시도한다

약 200ms를 읽어 채널을 나눈다. 복제 판정은 상관이 아니라 샘플 일치다. 게인을 맞춘 뒤 샘플의 98% 이상이 2 LSB 안에 들어가면 같은 신호가 두 채널에 복사된 것으로 본다. 두 마이크가 같은 목소리를 들어 상관이 높아도, 샘플이 다르면 방향 추정을 유지한다. 무음이면 대화 루프에서 최대 4번 더 확인한다.

판정은 `DirectionCapabilityDecider`가 한다.

| 조건 | 능력 |
| --- | --- |
| 녹음을 열지 못함 | `FAILED` |
| 채널 수 1 | `UNSUPPORTED_SINGLE_CHANNEL` |
| 채널은 2 이상이지만 같은 신호 | `UNSUPPORTED_DUPLICATE_CHANNELS` |
| 독립 채널 2개 이상 | `SUPPORTED_MULTI_CHANNEL` |

지원되지 않으면 녹음을 바로 닫아 음성 인식이 마이크를 쓰게 둔다.

## GCC-PHAT

구현 클래스는 `GccPhatEstimator`다.

1. 채널별 DC 평균을 제거한다.
2. 150Hz 1차 고역 통과를 적용한다.
3. Hann 창을 곱한다.
4. 두 배 길이의 2의 거듭제곱으로 제로 패딩한 뒤 FFT한다.
5. 교차 스펙트럼 `A * conj(B)`를 만든다.
6. 크기가 최대 빈의 5%보다 작은 빈은 0으로 둔다. 빈 주파수까지 PHAT로 나누면 피크가 무너진다.
7. 남은 빈은 크기로 나눠 PHAT 가중을 적용하고 역변환한다.
8. 물리적으로 가능한 지연 안에서 최댓값을 찾고, 이웃 샘플로 포물선 보간한다.
9. `sin(theta) = c * tau / d`로 방위각을 만든다. 기본 음속은 343m/s다.

필수 메서드는 `estimateDirection`, `calculateCrossCorrelation`, `calculateTimeDelay`, `calculateAzimuth`, `calculateConfidence`다. 각도는 난수로 만들지 않는다. 단위 테스트는 5샘플 지연된 잡음에서 지연을 복원하고, 4샘플 지연과 0.2m 간격에서 왼쪽 방위각을 확인했다.

채널 0이 먼저 들리면 음수 방위각이다. 실제 기기에서 좌우 채널 순서는 확인하지 못했다. `MicGeometryConfig.swapChannels`와 `axisOffsetDegrees`로 나중에 바꿀 수 있다.

## 기하와 신뢰도

`geometryTrusted`의 기본값은 false이고 간격 기본값은 0.08m다. 신뢰할 수 없는 기하는 `GccPhatDirectionEstimator`가 신뢰도에 0.75를 곱한다. 무음(RMS 0.008 미만)과 신뢰도 0.05 미만은 `isValid = false`다.

`DirectionSmoother`는 유효한 각만 지수 이동 평균으로 섞는다. 기본 계수는 0.4다. 신뢰도 0.55 이상에서 35°를 넘는 변화는 계수 0.75로 더 빨리 따라간다.

`DirectionWindow`는 최근 2.5초를 보관하고, 발화 구간 앞뒤 200ms 안의 유효 표본을 신뢰도 가중 원형 평균으로 묶는다. 구간 안 표본이 없으면 종료 시각 500ms 이내의 마지막 유효 값을 쓴다.

## 다른 추정기

`AudioDirectionEstimator` 구현은 두 개다.

- `GccPhatDirectionEstimator`: 다채널이고 계산이 유효할 때
- `UnsupportedDirectionEstimator`: 그 외. 방위각 0, 신뢰도 0, `isValid = false`

이후 SpeechCompass형 장치나 다른 알고리즘은 이 인터페이스의 새 구현으로 추가하면 된다. 현재 저장소는 그 하드웨어나 펌웨어를 포함하지 않는다.

## 음성 인식과의 마이크 공유

방향 루프가 마이크를 잡은 채 `SpeechRecognizer`가 `ERROR_AUDIO` 또는 `ERROR_RECOGNIZER_BUSY`를 내면 대화 ViewModel이 방향 추정을 끄고 인식을 한 번 재시도한다. 이 양보는 세션당 한 번만 해서 재시작이 반복되지 않게 한다. 인식 쪽의 무음과 타임아웃은 정상 재시작이고, 그 외 오류 6회면 자동 재시작을 멈춘다.

온디바이스 인식은 API 31 이상에서 `isOnDeviceRecognitionAvailable`이 true일 때만 `createOnDeviceSpeechRecognizer`를 쓴다. 아니면 일반 `SpeechRecognizer`를 쓰고, 네트워크 오류 문구를 상태에 남긴다.
