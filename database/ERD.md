# 주요 데이터 관계

현재 Flyway SQL과 엔티티에 기반한 관계 요약입니다. 전체 컬럼·제약은 [마이그레이션](../backend/src/main/resources/db/migration)을 기준으로 합니다.

```mermaid
erDiagram
    users ||--o{ albums : owns
    users ||--o{ photos : owns
    albums o|--o{ photos : groups
    photos ||--o{ training_sessions : anchors
    training_sessions ||--o{ questions : contains
    questions ||--o| answers : receives
    training_sessions ||--o| results : stores
    training_sessions ||--o| delayed_recalls : schedules
    delayed_recalls ||--o{ delayed_recall_facts : fixes
    photos o|--o{ delayed_recall_facts : references
```

세션의 대표 사진 연결과 질문의 근거 사진 목록은 다른 개념입니다. 앨범 전체에서 질문을 만들 수 있으며 질문별 근거 사진은 스냅샷으로 저장합니다.

- `delayed_recalls.source_session_id`는 유일하므로 원본 훈련당 평가 예약은 최대 하나입니다.
- `delayed_recall_facts`는 등록 순서·사진 ID·기준 정보와 채점 결과를 저장합니다.
- 기준 사진 삭제는 해당 사진 참조를 null로 변경합니다. 원본 훈련 삭제는 연결된 평가·기준 정보를 연쇄 삭제합니다.
- 훈련 이름은 앨범 제목과 `album_sequence`를 조합합니다. 순번은 삭제 후 재사용하지 않으며 앨범 이름 변경은 표시 이름에 반영됩니다.
- 과거 데이터에는 앨범 또는 기준 사진 연결이 없는 기록이 있을 수 있습니다.

[DB 설명](README.md) · [7일 평가](../backend/docs/DELAYED_RECALL.md)
