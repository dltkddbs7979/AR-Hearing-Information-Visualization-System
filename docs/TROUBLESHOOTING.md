# 오류 해결

- Gradle JVM 25 오류 → Use JVM 21 또는 JDK 17. Gradle/AGP 무리한 업그레이드 금지.
- Directory does not contain a Gradle build → `settings.gradle.kts`가 있는 KoreanLipSyncAR 폴더를 직접 열고 이전 프로젝트 닫기. gradle init 하지 않기.
- 모델 다운로드 오류 → `bash tools/fetch_model.sh` 후 재빌드. Mac 인터넷 확인.
- 카메라/얼굴 없음 → 권한 허용, 거리/조명/정면 확인, 디버그 FPS 확인. 일반 자막은 계속 작동해야 한다.
- 한국어 모델 미설치 → README 2절. 설치 안 해도 기존 STT 자막 사용 가능. 후보만 보고 싶다면 설정에서 검증 전 화자 추정 표시 활성화.
- 모델 실행 오류 → 실제 ONNX/라벨 파일, 변환 parity 보고서, Logcat 확인. 가중치나 라벨 파일을 임의 생성하지 않는다.
- 자막 미표시 → 마이크 권한, S24 한국어 음성 인식 서비스/언어팩, 기존 앱 비교. RecognitionStatus/Logcat 확인. 기기별 partial 이벤트 빈도는 다를 수 있다.
- USB 장치 없음 → 데이터 지원 케이블, USB 디버깅 허용, Android Studio Device Manager/adb devices 확인.
