# 화자 매칭과 좌표

질문 하나는 "이 문장이 화면의 어느 얼굴인가"이다. 확신이 없으면 답하지 않고 하단 자막으로 둔다.

## 좌표 변환

`CoordinateMapper`는 ML Kit 상자를 upright 분석 좌표로 취급한다. `rotationDegrees`가 90 또는 270이면 `ImageProxy`의 가로와 세로를 바꿔 기준 크기를 만든다. 이 가정은 ML Kit 샘플의 회전 처리와 같으며, 연결된 스마트폰에서 상자 정렬은 아직 확인하지 않았다. 디버그 모드의 상자가 얼굴과 어긋나면 이 가정을 먼저 의심하면 된다.

프리뷰 `ScaleType`은 `FILL_CENTER`다. 스케일은 `max(viewWidth / imageWidth, viewHeight / imageHeight)`이고, 잘린 만큼 원점을 옮긴다. 전면 카메라 폴백만 좌우를 뒤집는다.

얼굴 수평각은 화면 중심 기준이다.

```text
normalized = screenCenterX / viewWidth * 2 - 1
visibleFov = assumedSensorFov * (화면에 보이는 이미지 가로 / 전체 이미지 가로)
faceAzimuth = normalized * visibleFov / 2
```

기본 센서 수평 화각은 67°이고 `fovCalibrated`는 false다. 보정되지 않았으면 매칭 전에 오디오 신뢰도에 0.85를 곱한다. 중앙은 0°, 화면 왼쪽은 음수, 오른쪽은 양수다. 거울 프리뷰는 마이크 좌표에 맞추려고 부호를 바꾼다.

## 점수

`SpeakerMatchingEngine`은 활성 트랙과 일시 손실 트랙만 후보로 둔다.

방향 유사도는 `1 - |각도 차| / 90`이며 0 아래로 내리지 않는다. 90°를 넘으면 유사도는 0이다.

시간 일치는 얼굴 시각이 발화 시작 400ms 전에서 종료 400ms 후 사이면 1이다. 그보다 멀면 2초까지 선형으로 0이 된다.

안정성은 `hitCount / 8`을 1에서 자른 값이다.

기본 가중치는 방향 0.55, 추적 0.20, 시간 0.15, 안정성 0.10이다. `MatchingWeights`를 바꾸면 테스트와 동작이 같이 바뀐다.

## 거절

| 조건 | 상태 |
| --- | --- |
| 설정이 일반 자막 | `GLOBAL_MODE` |
| 화면 또는 분석 크기가 없음 | `COORDINATE_INVALID` |
| 후보 얼굴 없음 | `NO_FACE` |
| 방향이 무효이거나 신뢰도 0.35 미만 | `DIRECTION_UNAVAILABLE` |
| 얼굴 방위각을 만들지 못함 | `COORDINATE_INVALID` |
| 최고 점수 0.62 미만 | `LOW_CONFIDENCE` |
| 1위와 2위 차이가 0.08 미만 | `AMBIGUOUS` |
| 그 외 | `MATCHED` |

`MATCHED`인데 그 트랙의 화면 좌표가 없으면 자막 표시 단계에서 다시 일반 자막으로 내린다.

## 자막

`SubtitlePresenter`는 문장 id마다 앵커를 하나만 유지한다. 새 부분 결과가 오면 끝나지 않은 이전 부분 결과는 버린다. 최종 자막은 최대 3개이고 4초 뒤 사라진다. 얼굴이 움직이면 목표 좌표로 0.45씩 따라간다.

`SubtitleLayout`은 측정된 말풍선 크기로 얼굴 위쪽에 두고, 화면 밖이면 여백 안으로 당긴다. 겹치면 위로 올린다. 일반 자막은 하단 조작 영역 위에 쌓는다.

화자 위치 모드에서도 매칭이 거절되면 그 문장은 하단 자막이다. 일반 자막 모드는 방향이 맞아도 하단에만 둔다. 얼굴 상자는 두 모드 모두 그린다.
