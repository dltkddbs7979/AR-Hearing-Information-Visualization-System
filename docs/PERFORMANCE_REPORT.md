# 검증 결과

- 핵심 JVM 합성 테스트: 23개 PASS (tools/TEST_RESULTS.txt). 실제 한국어 모델 추론이나 인식 정확도 시험은 아니다.
- Python 변환 스크립트 문법 검사: 통과. 실제 모델 변환/수치 비교는 미수행.
- Android assembleDebug: Gradle distribution 다운로드 단계 UnknownHostException(services.gradle.org). SDK/기기 없음. tools/ANDROID_BUILD_LOG.txt 참고. APK 없음.
- 외부 모델 다운로드: DNS 제한. Face Landmarker 및 한국어 117문장 가중치 미포함. 실제 모델 다운로드 및 변환은 사용자 Mac에서 수행 필요.
- S24 FPS, CER/WER, P50/P95, 메모리, 발열, 30분 안정성: 미측정. 통계 수치를 임의로 작성하지 않음.
