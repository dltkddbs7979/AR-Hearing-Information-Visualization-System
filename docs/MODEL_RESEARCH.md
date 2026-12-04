# 모델 조사 (2026-12-02)

- MediaPipe Android: https://github.com/google-ai-edge/mediapipe-samples/tree/main/examples/face_landmarker/android — 다중 얼굴 및 입술 landmark, 모델 URL `tools/fetch_model.sh`. 적용 코드 작성, 다운로드/실기기 미검증.
- Lip Movement Net: https://github.com/sachinsdate/lip-movement-net — 시계열 입술 발화 감지 참고. dlib 특징과 MediaPipe 특징 호환이 확인되지 않아 가중치를 그대로 사용하지 않았다. 자체 경량 heuristic 구현.
- CVMC: https://github.com/Fangedan/CVMC — 음량과 입술 움직임의 시간적 관계 참고. 원본 STT의 RMS 콜백을 활용한다; 브라우저 원본을 복제한 것은 아니다.
- OLKAVS: https://github.com/IIP-Sogang/olkavs-avspeech ; https://arxiv.org/abs/2301.06375 — 영상 전용 V-model 결과 CER 26.64%; 표에 별도 V-model 가중치 링크 없음. AV 모델과 혼동 금지. 범용 VSR 가중치를 확보하지 못했다.
- Personalized Korean Lipreading: https://arxiv.org/abs/2609.28988 — 한국어 영상 전용 Conformer 연구(2026-09-24); 본 제작 중 가중치 배포 확인하지 못함.
- Light-ASD: https://github.com/Junhua-Liao/Light-ASD ; LASER: https://github.com/plnguyen2908/LASER_ASD — 시청각 발화자 탐지. 원본 PCM 필요성 및 STT 마이크 충돌을 피하기 위해 현재 이식하지 않음. 언어 텍스트 일치 검증 기능으로 주장하지 않는다.
- westhnu/articulation_therapy_app: https://github.com/westhnu/articulation_therapy_app/blob/main/realtime_lipreading_demo.py ; https://huggingface.co/westhnu/articulation-therapy-lipreading — 공개 모델 카드가 117개 한국어 문장, ResNet18+2-layer BiGRU, 30×112×112 RGB를 명시. 52MB checkpoint. 해당 아키텍처/입출력에 맞춰 별도 변환 및 Android inference 구현. 현재 환경 DNS 제한으로 가중치를 실제로 받지 못했다. 클래스 목록 및 영상 정확도 미검증. 기존 데모의 가운데 crop과 자동 입술 crop의 도메인 차이도 확인 필요.

모델 소스와 라이선스는 재사용 전 각각 확인한다. 실제 배포용 범용 한국어 VSR은 OLKAVS V-model 가중치 확보 또는 적법한 데이터로 학습/검증 → 전처리/토크나이저 재현 → ONNX/모바일 변환 → 발화 구간 정렬 및 CTC/문자 점수 비교가 필요하다. 현 ZIP은 이 단계 완료본이 아니다.
