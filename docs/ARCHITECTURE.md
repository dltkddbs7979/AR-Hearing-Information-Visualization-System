# 아키텍처

앱은 카메라, 음성 인식, 오디오 방향을 서로 다른 코루틴과 콜백에서 갱신하고, 대화 화면 ViewModel에서만 자막으로 합친다.

## 모듈

| 경로 | 역할 |
| --- | --- |
| `domain/model` | `FaceTrack`, `SpeechSegment`, `AudioDirection`, `SpeakerMatch`, `SubtitleAnchor`, 설정과 기하 |
| `domain/repository` | 얼굴, 음성, 방향, 설정의 인터페이스 |
| `domain/usecase` | `MatchSpeakerUseCase` |
| `data/camera` | CameraX 바인딩, ML Kit 얼굴·입 윤곽, 프레임 통계 |
| `data/recognition` | SpeechRecognizer 수명, 재시작, 같은 경로의 발화 구간 |
| `data/audio` | 장치 probe, AudioRecord 루프. 방향 추정이 꺼지면 마이크를 열지 않는다 |
| `data/repository` | DataStore 설정 |
| `core/vision` | Track ID, 입 열림, 입 움직임 |
| `core/audio` | GCC-PHAT, 평활화, 발화 구간 방향 집계 |
| `core/coordinate` | 분석 좌표에서 화면 좌표, 화면 좌표에서 방위각 |
| `core/matching` | 입·음성 화자 점수, 방위각 점수, 자막 수명, 말풍선 배치 |
| `presentation` | 홈, 대화, 설정, 오버레이 |

Hilt `Singleton`으로 저장소와 추정기를 넣고, 화면 상태는 `@HiltViewModel`이 가진다. `core` 클래스는 Android 타입을 쓰지 않는다.

## 데이터 모델

`FaceTrack`은 분석 좌표의 상자와 중심, 시각, 추적 신뢰도, `ACTIVE` / `TEMPORARILY_LOST`, 입 열림, 입 너비, 입 품질, 입 움직임 점수, 지속 여부를 가진다. 화면 좌표는 ViewModel이 `CoordinateMapper.toScreen`으로 채운다. 검출에 실패해도 900ms 동안은 트랙을 지우지 않는다.

`SpeechSegment`는 같은 발화의 부분 결과와 최종 결과가 한 `speechId`를 공유한다. 시작 시각은 발화 시작 또는 첫 부분 결과이고, 끝 시각은 결과가 올 때마다 갱신된다. 신뢰도 배열이 없으면 `confidenceKnown`은 false다.

`AudioDirection`은 평활화된 방위각, 원래 방위각, 신뢰도, 시각, 유효 여부, 추정 방법, 기하 가정 여부를 가진다. 단일 채널이면 `estimationMethod`는 `UNSUPPORTED`이고 `isValid`는 false다.

`SpeakerMatch`는 문장과 트랙, 점수, 시각, 상태를 묶는다. 상태가 `MATCHED`가 아니면 `trackId`는 null이다. 대화 화면의 자막 앵커는 방위각 매칭이 아니라 `ActiveSpeakerMatcher` 결과로 정한다. GCC-PHAT 결과는 디버그와 다채널 경로에 남긴다.

`SubtitleAnchor`는 화면에 올릴 문장이다. `isGlobal`이면 하단 자막이고, 아니면 얼굴 위 말풍선이다. 최종 자막은 마지막 갱신 후 4초 뒤에 사라진다.

## 스레드

- 카메라 분석 실행기는 단일 백그라운드 스레드다. ML Kit가 끝나면 `ImageProxy`를 닫는다. 분석이 끝나기 전에는 다음 프레임을 쌓지 않고, 전략은 `KEEP_ONLY_LATEST`다.
- AudioRecord 읽기는 `ar-audio-direction` 스레드에서 블로킹한다. 중지하면 `stop()`으로 읽기를 깨운 뒤 스레드가 release한다.
- SpeechRecognizer 생성, 시작, 해제는 메인 스레드다.
- StateFlow 수집과 Compose 갱신은 `viewModelScope`의 메인 디스패처다.
- 화면을 떠나면 ViewModel `onCleared`에서 음성 인식 destroy, AudioRecord 중지, CameraX unbind, 얼굴 검출기 close를 호출한다.

## 화면

홈은 권한과 방향 추정 가능 여부를 보여 주고, 둘 다 허용된 뒤에만 대화 화면으로 간다. 대화 화면은 프리뷰, 얼굴 상자, 화자 말풍선, 일반 자막, 상태, 종료 버튼으로 구성된다. 디버그는 설정에서 켤 때만 얼굴 수, Track ID, 화면 중심, 방위각, 신뢰도, 매칭 상태, FPS, 처리 시간을 보여 준다.

회전은 액티비티를 다시 만들지 않고 `configChanges`로 받는다. 방향이 바뀌면 프리뷰를 다시 바인딩하고, 뷰 크기가 바뀌면 자막 좌표를 다시 계산한다.

## 실패 격리

방향 추정이 실패하거나 설정에서 꺼져 있어도 얼굴 검출과 음성 인식 루프는 멈추지 않는다. 음성 인식 서비스가 없으면 그 사실만 상태에 남긴다. 카메라가 없으면 프리뷰 없이 안내 문구를 보여 준다. 재시작은 무음과 타임아웃을 실패로 세지 않고, 그 외 오류가 6회면 자동 재시작을 멈춘다.
