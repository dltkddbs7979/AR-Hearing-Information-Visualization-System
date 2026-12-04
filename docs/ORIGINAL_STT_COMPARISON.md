# 기존 STT 보존

원본 ZIP의 SpeechRecognitionRepositoryImpl.kt와 새 프로젝트를 직접 diff. tools/STT_changes.diff 참고. 온디바이스 인식 가능 시 우선 사용, ko-KR, 부분 결과 true, 후보 3개, 최소 발화 1200ms, 완료 무음 1400ms, 가능 무음 900ms, 재시작/오류 처리 및 결과 publish 로직 동일. 추가한 부분은 MutableSharedFlow의 BEGIN/RMS/END 이벤트 전달 뿐. 기존 코드의 STT 엔진/설정과 달리 UI 생명주기 연결 및 권한/서비스 visibility는 별도로 변경했다. 원본 오류 회복 로직 자체의 제한 및 네트워크 상태에 따라 동작 차이 가능. 실기기 A/B 비교 미수행.
