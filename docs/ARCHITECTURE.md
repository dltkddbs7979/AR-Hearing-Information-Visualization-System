# 아키텍처

STT(original SpeechRecognizer) → SpeechSegment(StateFlow) → SubtitlePresenter → Compose overlay/global

CameraX(KEEP_ONLY_LATEST) → MediaPipe(Video) → FaceTracker → lip motion/RMS 후보 → 독립 검증 작업 → 자막 anchor만 업데이트.

UI/인식 콜백은 main, 얼굴 분석은 single-thread executor, 한국어 ONNX 추론은 Dispatchers.Default에서 1건만 실행. 현재 final segment 검증만 수행. 중간 결과는 원본 STT로 즉시 반영. 기존 설정/인식기 재사용/재시작 지연은 유지. 모델 입력 영상은 메모리 한정, 5초/최대 160 frames per track, 화면 이탈·세션 종료 시 폐기. 세션 시작/발화 ID/최신 텍스트 및 현재 얼굴 유효성을 확인해 늦은 결과를 차단. Candidate(추정), global(미확정), 제한 문장 모델 일치(실험)를 구분한다.

기존 AudioRecord/GCC 경로를 실행하지 않는다. 모델 검증은 음량/시점 콜백과 영상만 사용. S24의 독립 마이크 채널에 의존하지 않는다. 모델 입력은 RGB 112×112 30frames, 0~1, [1,30,3,112,112], 출력 117 logits. 비교는 NFKC 공백/구두점 제거 후 동일 라벨, softmax 점수 >=0.75 및 다른 후보와 차이 >=0.25 초기 실험 임계치. 실기기 재보정 필요. 모델은 자유 문장 불가. 다중 발화 분리 미지원.
