# 뮤징(musing) — ERD

> DB: **MySQL 8 / MariaDB 10.6+ 호환** · 엔진 InnoDB · 문자셋 `utf8mb4`
> 프론트 핸드오프 문서(`FRONTEND_HANDOFF.md`) §3·§6 기준.

## 관계 요약

- `USER` 1 : N `DIARY` — 한 사용자가 여러 일기를 씀
- `USER` 1 : N `REFRESH_TOKEN` — 기기별 로그인 세션(로그아웃·무효화용)
- `DIARY` 1 : N `DIARY_TRACK` — 일기 하나에 "나의 음악(MY)" + "오늘의 추천(RECOMMENDED)" 최대 2건
- `TRACK` 1 : N `DIARY_TRACK` — 같은 곡이 여러 일기에서 재사용 가능 (곡 마스터 정규화)
- `USER` 1 : N `DAILY_RECOMMENDATION` — 날짜마다 받은 추천곡(처음 곡·다시 뽑은 곡)과 다시 뽑기 사용 여부

핵심 제약:
- `DIARY (user_id, diary_date)` **UNIQUE** — 하루 한 개의 일기
- `DIARY_TRACK (diary_id, role)` **UNIQUE** — 한 일기에 MY 1개, RECOMMENDED 1개
- `TRACK (name, artist)` **UNIQUE** — 동일 곡 중복 저장 방지(선택)
- `DAILY_RECOMMENDATION (user_id, rec_date)` **UNIQUE** — 하루 한 번 받기

## 다이어그램

```mermaid
erDiagram
    USER ||--o{ DIARY : writes
    USER ||--o{ REFRESH_TOKEN : has
    DIARY ||--o{ DIARY_TRACK : has
    TRACK ||--o{ DIARY_TRACK : referenced_by
    USER ||--o{ DAILY_RECOMMENDATION : receives

    USER {
        bigint   id PK
        varchar  email "UNIQUE"
        varchar  nickname
        varchar  provider "kakao|naver|google|apple"
        varchar  provider_id
        datetime created_at
        datetime updated_at
    }
    DIARY {
        bigint   id PK
        bigint   user_id FK
        date     diary_date
        datetime created_at
        datetime updated_at
    }
    TRACK {
        bigint   id PK
        varchar  name
        varchar  artist
        varchar  isrc "UNIQUE, 곡 식별"
        varchar  album
        varchar  artwork_url
        varchar  preview_url
        decimal  valence "감정특성 캐시"
        decimal  energy
        decimal  acousticness
        decimal  tempo
        varchar  features_source
        datetime features_fetched_at
        datetime features_retry_after
        varchar  english_name
        varchar  english_artist
        datetime created_at
    }
    DIARY_TRACK {
        bigint   id PK
        bigint   diary_id FK
        bigint   track_id FK
        varchar  role "MY|RECOMMENDED"
        datetime created_at
    }
    DAILY_RECOMMENDATION {
        bigint   id PK
        bigint   user_id FK
        date     rec_date
        bigint   first_track_id FK "처음 받은 곡"
        bigint   first_seed_track_id FK "그때의 나의 음악"
        bigint   second_track_id FK "다시 뽑은 곡"
        bigint   second_seed_track_id FK "그때의 나의 음악"
        boolean  reroll_used "기록을 지워도 유지"
        datetime created_at
        datetime updated_at
    }
    REFRESH_TOKEN {
        bigint   id PK
        bigint   user_id FK
        varchar  token_hash "UNIQUE"
        datetime expires_at
        datetime created_at
    }
```

## 고정값(enum) — 프론트 문자열과 반드시 일치

| 컬럼 | 허용값 |
|---|---|
| `diary_track.role` | `MY` `RECOMMENDED` |
| `user.provider` | `kakao` `naver` `google` `apple` |

> 기분·날씨·한마디는 기기에만 저장하므로 DB에 컬럼이 없습니다. 기분과 날씨는 추천을 계산할 때 요청으로만 받습니다.

## TRACK 컬럼 상세

| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| `id` | BIGINT | PK, AUTO_INCREMENT | 곡 식별자 |
| `name` | VARCHAR(255) | NOT NULL | 곡명 |
| `artist` | VARCHAR(255) | NOT NULL | 가수 |
| `isrc` | VARCHAR(15) | UNIQUE, NULL | 국제 표준 녹음 코드 — 곡 식별·중복제거(있을 때 우선) |
| `album` | VARCHAR(255) | NULL | 앨범명 |
| `artwork_url` | VARCHAR(500) | NULL | 앨범 커버(iTunes 600×600) |
| `preview_url` | VARCHAR(500) | NULL | 30초 미리듣기 URL |
| `valence` | DECIMAL(4,3) | NULL | 감정 밝기 0(어두움)~1(밝음) — 추천 랭킹용 캐시 |
| `energy` | DECIMAL(4,3) | NULL | 격렬함 0(차분)~1(격렬) — arousal 근사 |
| `acousticness` | DECIMAL(4,3) | NULL | 어쿠스틱 정도 0~1 |
| `tempo` | DECIMAL(6,2) | NULL | BPM |
| `features_source` | VARCHAR(20) | NULL | 특성 출처 — `reccobeats` / `essentia` / `acousticbrainz` |
| `features_fetched_at` | DATETIME | NULL | 특성 조회·분석 시각 |
| `features_retry_after` | DATETIME | NULL | 분석할 음원이 없던 곡을 다시 물어볼 시각 |
| `english_name` / `english_artist` | VARCHAR(255) | NULL | 미국 스토어의 표기. 한글 제목으로 감정값을 못 찾을 때 쓴다 |
| `created_at` | DATETIME | DEFAULT now | 최초 저장 시각 |

- **UNIQUE(isrc)** — ISRC가 있으면 이걸로 정확히 곡 식별·중복 방지(NULL은 다중 허용). **UNIQUE(name, artist)** — ISRC 없는 곡의 폴백 중복 방지.
- `valence`~`features_fetched_at` 는 **감정 특성 캐시**: 외부(ReccoBeats)나 자체 분석(Essentia)에서 한번 얻어 저장 후 재사용 → 재조회·재분석 없음. 값이 `NULL`이면 아직 미분석 상태. 상세는 `RECOMMENDATION.md`.

## 설계 노트

- **Track 정규화 vs 임베드**: 곡을 별도 마스터로 두면 통계(가장 많이 등장한 곡 등)와 중복 제거에 유리. 단순함을 우선한다면 `diary`에 `my_track_*`, `today_track_*` 컬럼으로 임베드하는 대안도 가능(핸드오프 §6). 본 설계는 **정규화안**을 채택.
- **캘린더 조회**(`GET /diaries?month=`)는 `diary.user_id + diary_date` 인덱스로 커버. 앨범 커버는 `DIARY_TRACK(role=MY 우선, 없으면 RECOMMENDED)`의 `track.artwork_url`.
- **TRACK의 감정 특성**(`valence·energy·acousticness·tempo`)은 추천 랭킹용 캐시. 외부(ReccoBeats 등)에서 한번 조회해 저장하고 재사용 → API 호출 절감. 상세는 `RECOMMENDATION.md`.
- **REFRESH_TOKEN**은 리프레시 토큰을 **해시로** 저장(원문 유출 대비). 로그아웃 시 행 삭제, "모든 기기 로그아웃"은 `user_id`로 일괄 삭제. 만료 토큰은 배치로 정리.
- **DAILY_RECOMMENDATION**은 오늘의 곡 흐름의 상태다(받기 → 다시 뽑기 → 저장). 기분·날씨는 **저장하지 않는다** — 곡을 고를 때만 쓰고 버린다. 기록(`DIARY`)은 이 행에서 고른 쪽(`first_*`/`second_*`)을 복사해 만든다. 기록을 지우면 곡 칸만 비우고 `reroll_used`는 남겨, 지우고 다시 받아도 다시 뽑기가 늘지 않는다.
- **삭제 정책**: hard delete 채택. 일기/유저 삭제 시 FK `ON DELETE CASCADE`로 하위 정리. (soft delete가 필요하면 `deleted_at DATETIME NULL` 추가.)
- `created_at`/`updated_at`은 `DEFAULT CURRENT_TIMESTAMP` / `ON UPDATE CURRENT_TIMESTAMP`로 DB 레벨 관리 가능.
