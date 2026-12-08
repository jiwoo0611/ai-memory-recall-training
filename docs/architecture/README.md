# 시스템 구조와 데이터 흐름

## 서비스 구성

```mermaid
flowchart TD
  U["React 웹 화면"] --> A["Spring Boot API"]
  A --> D["MySQL"]
  A --> S["Cloudflare R2 사진 저장소"]
  A --> G["Gemini"]
```

실제 서비스 코드는 `frontend/`, `backend/`에 있습니다. 로컬 체험은 MySQL 대신 H2 파일 DB와 로컬 사진 저장을 사용합니다. 인증된 API가 사용자 소유권을 확인하고 AI 키는 서버에서만 사용합니다.

## 훈련과 평가

1. 사용자가 앨범을 생성하고 그 앨범에 사진을 업로드합니다. 다른 여행 사진을 지역 이름만으로 합치지 않습니다.
2. 서버가 촬영 정보와 사진 분석 단서를 묶어 대표 장면·근거를 검사하고 질문을 생성합니다.
3. 사용자는 일반 퀴즈 또는 7일 평가 참여를 선택합니다. 평가를 선택할 때만 사진별 실제 경험 정보를 등록합니다.
4. 객관식 답변을 저장된 정답과 비교하고 훈련 결과를 저장합니다. 재훈련은 새 세션으로 남깁니다.
5. 평가 참여자는 훈련 완료 168시간 후 사진·보기 없이 자유 서술을 제출합니다.
6. 서버는 답변을 먼저 저장하고 Gemini에 기준 정보별 의미 비교를 요청합니다.
7. 검증된 채점 결과를 저장하고 회상률·항목별 인용 근거를 반환합니다. 오류 시 제출 내용은 보존하고 재시도를 지원합니다.

## 구현 위치

| 처리 | 코드 |
| --- | --- |
| 앨범 지정 업로드 | [PhotoUploadService](../../backend/src/main/java/com/konkuk/memory/service/PhotoUploadService.java) |
| 사진 분석 | [GeminiPhotoAnalysisClient](../../backend/src/main/java/com/konkuk/memory/service/GeminiPhotoAnalysisClient.java) |
| 질문 생성 조정 | [AlbumQuestionGenerationService](../../backend/src/main/java/com/konkuk/memory/service/AlbumQuestionGenerationService.java) |
| 객관식 결과 저장 | [QuizSubmissionService](../../backend/src/main/java/com/konkuk/memory/service/QuizSubmissionService.java) |
| 평가 등록·답변 저장 | [DelayedRecallService](../../backend/src/main/java/com/konkuk/memory/service/DelayedRecallService.java) |
| AI 채점·결과 저장 | [DelayedRecallGradingService](../../backend/src/main/java/com/konkuk/memory/service/DelayedRecallGradingService.java) |

[ERD](../../database/ERD.md) · [AI 처리](../../ai/README.md) · [평가 방법](../evaluation/README.md)
