# 뮤징(musing) — API 명세서

Spring Boot 백엔드(`musing_BE`)용 REST API 명세. 프론트(Flutter) 핸드오프 문서 기준.

- **Base URL**: `https://api.musing.app` (로컬: `http://localhost:8080`)
- **버전 프리픽스**: `/api/v1`
- **인코딩**: `application/json; charset=utf-8`
- **인증**: `Authorization: Bearer <accessToken>` (JWT). 로그인·검색·추천 프록시 외 대부분 인증 필요.
- **날짜 형식**: `date`는 `YYYY-MM-DD`, 타임스탬프는 ISO-8601 `YYYY-MM-DDTHH:mm:ssZ`.

---

## 0. 공통 규약

### 0.1 공통 응답 래퍼

```jsonc
// 성공
{ "success": true, "data": { /* 리소스 */ } }
// 실패
{ "success": false, "error": { "code": "DIARY_NOT_FOUND", "message": "해당 날짜의 일기가 없습니다." } }
```

### 0.2 상태 코드

| 코드 | 의미 |
|---|---|
| 200 | 조회/수정 성공 |
| 201 | 생성 성공 |
| 204 | 삭제 성공(본문 없음) |
| 400 | 잘못된 요청(검증 실패) |
| 401 | 인증 실패/토큰 만료 |
| 403 | 권한 없음(타인 리소스) |
| 404 | 리소스 없음 |
| 409 | 충돌(같은 날짜 일기 중복 등) |
| 500 | 서버 오류 |
| 503 | 일시적으로 처리 불가(추천 후보 없음 등) — 잠시 후 재시도 |

### 0.3 공통 에러 코드

`VALIDATION_ERROR`, `UNAUTHORIZED`, `FORBIDDEN`, `UNSUPPORTED_PROVIDER`, `INVALID_SOCIAL_TOKEN`, `INVALID_REFRESH_TOKEN`, `USER_NOT_FOUND`, `DIARY_NOT_FOUND`, `DIARY_ALREADY_EXISTS`, `FUTURE_DATE_NOT_ALLOWED`, `NOT_TODAY`, `MY_TRACK_CLOSED`, `RECOMMENDATION_NOT_ISSUED`, `REROLL_LIMIT_EXCEEDED`, `RECOMMENDATION_UNAVAILABLE`, `DATA_CONFLICT`, `RATE_LIMIT_EXCEEDED`, `EXTERNAL_API_ERROR`, `EXTERNAL_API_TIMEOUT`, `EXTERNAL_API_UNAVAILABLE`, `INTERNAL_ERROR`.

> `DATA_CONFLICT`(409)는 일기 중복 외의 DB 제약 충돌입니다. 대개 같은 요청이 동시에 두 번
> 들어온 경우이므로, 클라이언트는 한 번 재시도하면 됩니다.

### 0.4 고정값(enum)

| 항목 | 허용값 |
|---|---|
| `mood` | `기쁨` `우울` `슬픔` `화남` `평온` `보통` `답답` `모름` |
| `weather` | `맑음` `흐림` `비` `눈` `바람` |
| `provider` | `kakao` `naver` `google` `apple` |
| `track role` | `MY` `RECOMMENDED` |
| `pick` | `FIRST`(처음 받은 곡) `SECOND`(다시 뽑은 곡) |

> `mood`/`weather`는 **추천 요청(3장) 본문에만** 쓰며 한글 문자열 그대로 주고받습니다(추천 태그 매핑 키). 곡을 고르는 데만 쓰고 **서버에 저장하지 않습니다** — 추천 상태(3장)에도 남지 않습니다.

### 0.5 공통 모델 — TrackInfo

```jsonc
{
  "id": 12,                  // 서버 저장 후 부여(검색 결과 단계에선 null 가능)
  "name": "밤편지",           // 필수, 최대 255자
  "artist": "아이유",         // 필수, 최대 255자
  "album": "밤편지",          // nullable, 최대 255자
  "artworkUrl": "https://...600x600.jpg", // nullable, 최대 500자
  "previewUrl": "https://...preview.m4a"  // nullable, 최대 500자
}
```

> 길이 제한은 DB 컬럼과 같습니다. 넘으면 저장 전에 `VALIDATION_ERROR`(400)로 거절합니다.

### 0.6 기록의 "오늘"

**하루는 새벽 4시(KST)에 바뀝니다.** 04:00부터 다음 날 03:59:59까지가 하루이고, 기록 날짜는 `현재 KST 시각 - 4시간`의 날짜입니다.

| KST 시각 | 오늘 |
|---|---|
| 12/22 23:59 | 12/22 |
| 12/23 00:30 | 12/22 |
| 12/23 03:59 | 12/22 |
| 12/23 04:00 | 12/23 |

받기·다시 뽑기, 미래 날짜 검사, 통계가 모두 이 기준을 씁니다. 클라이언트도 같은 규칙으로 날짜를 보내야 합니다. `createdAt`과 토큰 만료는 실제 시각입니다.

---

## 1. 인증 (Auth)

### 1.1 소셜 로그인
`POST /api/v1/auth/login`  · 인증 불필요

프론트가 소셜 SDK로 받은 자격증명을 서버에 전달 → 서버가 검증 후 자체 JWT 발급.

**Request**
```jsonc
{
  "provider": "kakao",        // kakao | naver | google | apple
  "idToken": "<제공자별 자격증명>",
  "state": "<네이버 전용>",     // 네이버만 필수, 그 외 제공자는 생략
  "nickname": "예성"           // 최초 가입 시 선택(없으면 소셜 프로필 사용)
}
```

**⚠️ `idToken`에 넣을 값은 제공자마다 다릅니다.**

| provider | `idToken`에 넣을 값 | `state` | 서버가 검증하는 것 |
|---|---|---|---|
| `google` | id_token | 불필요 | 토큰 서명 + `aud` = 우리 client id |
| `apple` | id_token | 불필요 | 토큰 서명 + `aud` = 우리 client id |
| `kakao` | id_token (OIDC) | 불필요 | 토큰 서명 + `aud` = 우리 앱 키 |
| `naver` | **인가 코드(authorization code)** | **필수** | 우리 client_id/secret으로 코드를 직접 교환 |

> **서버에 키가 설정되지 않은 제공자로 로그인하면 `UNSUPPORTED_PROVIDER`(400)가 나갑니다.**
> 제공자를 순차적으로 붙이는 중이라 그렇습니다. 프론트는 이 코드를 "해당 로그인 수단 사용 불가"로
> 처리하면 됩니다.

> **카카오는 OIDC id_token입니다** — access_token이 아닙니다. Flutter SDK의 `OAuthToken.idToken`을
> 그대로 보내면 됩니다. 이걸 쓰려면 Kakao Developers 콘솔에서 **OpenID Connect 활성화**가 필요합니다.

> **네이버만 인가 코드인 이유:** 네이버는 OIDC를 제공하지 않고, "이 토큰이 우리 앱에 발급된
> 것인가"를 확인해 주는 API도 없습니다. 액세스 토큰을 그대로 받으면 제3자가 자기 앱으로 모은
> 토큰을 우리 로그인에 던져 남의 계정이 될 수 있습니다(토큰 치환). 인가 코드를 받아 서버가
> client_secret으로 직접 교환하면, 교환에 성공했다는 사실 자체가 우리 앱 발급 증거가 됩니다.
> 프론트는 네이버 로그인 콜백에서 받은 `code`와 `state`를 그대로 보내면 됩니다.

**Response 200**
```jsonc
{
  "success": true,
  "data": {
    "accessToken": "eyJhbGc...",
    "refreshToken": "eyJhbGc...",
    "tokenType": "Bearer",
    "expiresIn": 3600,
    "user": { "id": 1, "email": "user@kakao.com", "nickname": "예성", "provider": "kakao" },
    "isNewUser": true
  }
}
```

### 1.2 토큰 재발급
`POST /api/v1/auth/refresh`  · 인증 불필요

리프레시 토큰은 **1회용**입니다. 재발급할 때마다 회전하며, 쓴 토큰을 다시 보내면
`INVALID_REFRESH_TOKEN`(401)입니다. 또 한 사용자당 활성 세션은 **최대 5개**로,
6번째 로그인부터 가장 오래된 세션이 밀려나 로그아웃됩니다.

```jsonc
// Request
{ "refreshToken": "eyJhbGc..." }
// Response 200
{ "success": true, "data": { "accessToken": "...", "refreshToken": "...", "expiresIn": 3600 } }
```

### 1.3 내 정보
`GET /api/v1/auth/me`  · 인증 필요

```jsonc
{ "success": true, "data": { "id": 1, "email": "user@kakao.com", "nickname": "예성", "provider": "kakao", "createdAt": "2026-07-01T09:00:00Z" } }
```

### 1.4 로그아웃
`POST /api/v1/auth/logout`  · 인증 필요 — refreshToken 무효화. **204**.

```jsonc
// Request (바디 전체가 선택)
{ "refreshToken": "eyJhbGc..." }   // 주면 이 기기만 로그아웃
// 바디를 생략하면 이 사용자의 모든 기기에서 로그아웃
```

### 1.5 회원 탈퇴 (계정 삭제)
`DELETE /api/v1/auth/withdraw`  · 인증 필요 — 사용자 계정과 **모든 개인 데이터**(일기·곡 연결·추천 상태·리프레시 토큰)를 삭제. FK `ON DELETE CASCADE`로 하위 일괄 정리. **204**.
> 🍎 **App Store 5.1.1**: 계정 생성을 지원하는 앱은 **앱 내 계정 삭제**를 반드시 제공(비활성화만으론 리젝). 삭제는 앱에서 쉽게 찾을 수 있어야 하며 개인 데이터까지 지워야 함.

---

## 2. 일기 (Diary)

### 2.1 월별 기록 조회 (캘린더용)
`GET /api/v1/diaries?month=YYYY-MM`  · 인증 필요

`calendar_screen.dart`의 `_diaryDays`/`_musicDays` 더미를 대체.

**Response 200**
```jsonc
{
  "success": true,
  "data": {
    "month": "2026-08",
    "days": [
      {
        "date": "2026-08-02",
        "hasMusic": true,                            // 직접 고른 곡(MY)이 있는지
        "coverArtworkUrl": "https://...600x600.jpg" // RECOMMENDED 우선, 없으면 MY
      },
      { "date": "2026-08-03", "hasMusic": false, "coverArtworkUrl": "https://..." }
    ]
  }
}
```
> `days`는 기록이 있는 날만 반환(빈 날 생략). 프론트에서 Set으로 변환해 사용.

### 2.2 특정 날짜 일기 상세
`GET /api/v1/diaries/{date}`  · 인증 필요 · `date = YYYY-MM-DD`

**Response 200**
```jsonc
{
  "success": true,
  "data": {
    "id": 101,
    "date": "2026-08-02",
    "myTrack": { "id": 12, "name": "밤편지", "artist": "아이유", "album": "밤편지", "artworkUrl": "...", "previewUrl": "..." },
    "todayTrack": { "id": 33, "name": "Through the Night", "artist": "IU", "album": "...", "artworkUrl": "...", "previewUrl": "..." },
    "createdAt": "2026-08-02T21:10:00Z",
    "updatedAt": "2026-08-02T21:10:00Z"
  }
}
```
없으면 **404** `DIARY_NOT_FOUND`.

### 2.3 일기 작성 (오늘의 곡 저장)
`POST /api/v1/diaries`  · 인증 필요

그날 받은 추천곡(3장) 중 하나를 골라 기록합니다. **곡 정보를 직접 보내지 않습니다** — 곡과 나의 음악은
서버가 기억한 추천 상태에서 가져옵니다. 직접 받으면 추천받지 않은 곡도 기록할 수 있어 다시 뽑기 제한이 무의미해집니다.

**Request**
```jsonc
{
  "date": "2026-08-02",   // 필수
  "pick": "SECOND"        // 필수 — FIRST(처음 곡) | SECOND(다시 뽑은 곡)
}
```
**Response 201** — 2.2와 동일한 상세 객체. `myTrack`은 고른 곡을 받을 때 함께 보낸 나의 음악(없으면 `null`).

| 상황 | 응답 |
|---|---|
| `pick` 누락·잘못된 값 | **400** `VALIDATION_ERROR` |
| 미래 날짜 (오늘은 0.6 기준) | **400** `FUTURE_DATE_NOT_ALLOWED` |
| 그날 받은 곡이 없음 / 다시 뽑지 않았는데 `SECOND` | **409** `RECOMMENDATION_NOT_ISSUED` |
| 이미 저장함 | **409** `DIARY_ALREADY_EXISTS` |

> 오늘인지 검사하지 않습니다. 03:59에 받고 04:01에 저장해도 그날 받은 곡이 있으면 그날 기록이 됩니다.
> 기분·날씨·한마디는 기기에만 저장합니다.

### 2.4 나의 음악 담기·바꾸기
`POST /api/v1/diaries/{date}/my-track`  · 인증 필요

저장한 기록의 나의 음악을 **그날에만** 담거나 바꿉니다. 이미 담은 곡이 있으면 새 곡으로 바뀝니다. 오늘의 음악은 그대로입니다
(추천을 다시 하지 않습니다).

**Request** — TrackInfo. `name`·`artist` 필수.
```jsonc
{ "name": "밤편지", "artist": "아이유", "album": "...", "artworkUrl": "...", "previewUrl": "..." }
```
**Response 201** — 2.2와 동일한 상세 객체.

| 상황 | 응답 |
|---|---|
| `date`가 오늘(0.6)이 아님 | **400** `MY_TRACK_CLOSED` |
| 저장한 기록이 없음 | **404** `DIARY_NOT_FOUND` |

> 기록을 통째로 고치는 `PUT /api/v1/diaries/{date}`는 없습니다. 호출하면 **405** `METHOD_NOT_ALLOWED`.

### 2.5 일기 삭제
`DELETE /api/v1/diaries/{date}`  · 인증 필요 — **204**. 연결된 `diary_track`도 함께 삭제.

같은 날 다시 받을 수 있도록 그날 추천 상태의 곡 칸도 비웁니다. **다시 뽑기 사용 여부는 남깁니다** — 지우고 다시 받는 것으로
다시 뽑기 횟수를 늘릴 수 없습니다.


### 2.6 음악 아카이브
`GET /api/v1/diaries/tracks?cursor={커서}&limit=20`  · 인증 필요

기록에 담긴 곡을 **최신순**으로 모아 봅니다. 월별 조회(2.1)는 커버 URL만 주기 때문에,
이걸로 만들지 않으면 날짜마다 상세(2.2)를 따로 불러야 해서 1년치면 요청이 수백 개가 됩니다.

| 파라미터 | 제약 |
|---|---|
| `cursor` | 선택. 이전 응답의 `nextCursor`를 그대로 넘긴다. 없으면 첫 페이지 |
| `limit` | 선택(기본 20). **1~100** — 벗어나면 `VALIDATION_ERROR`(400) |

**Response 200**
```jsonc
{
  "success": true,
  "data": {
    "items": [
      {
        "date": "2026-08-03",
        "name": "밤편지", "artist": "아이유", "album": "밤편지",
        "artworkUrl": "https://...", "previewUrl": "https://...",
        "role": "MY"               // MY | RECOMMENDED
      }
    ],
    "nextCursor": "2026-08-03:41"  // 마지막 페이지면 null
  }
}
```

- 일기 하나에 `MY`와 `RECOMMENDED`가 모두 있으면 **같은 날짜가 두 번** 나옵니다.
- `nextCursor`는 `yyyy-MM-dd:id` 형식이지만 **해석하지 말고 받은 그대로** 넘기세요. 형식이 깨지면 `VALIDATION_ERROR`(400)입니다.
- 커서에 날짜뿐 아니라 id가 함께 들어가는 이유는, 같은 날짜에 곡이 둘일 때 페이지 경계가 그 사이를 지나면 곡이 누락되거나 중복되기 때문입니다.
---

## 3. 오늘의 곡 (Recommendation)

받은 곡을 **서버가 기억합니다.** 앱을 껐다 켜도 같은 곡이 보이고, 다시 뽑기는 하루 한 번으로 제한됩니다.
알고리즘은 `RECOMMENDATION_STAGE2.md`.

```
GET  /recommendations/{오늘}          → picks: []                 (아직 안 받음 → S4)
POST /recommendations/{오늘}          → picks: [FIRST]            (S5)
POST /recommendations/{오늘}/reroll   → picks: [FIRST, SECOND]    (S6, 하루 1회)
POST /diaries {date, pick}            → 기록 저장                  (S7)
```

> 🔒 **프라이버시**: 기분·날씨는 **요청 본문**으로만 보냅니다(쿼리 문자열은 접근 로그에 남음). 곡을 고르는 데만 쓰고 저장하지 않으므로,
> 앱을 다시 열었을 때 S5의 기분·날씨 표시는 **기기에 저장한 값**으로 되살려야 합니다.

> 이전의 `GET /api/v1/recommendations?mood=...`(상태 없이 곡만 주던 API)는 **없앴습니다.** 남겨 두면 다시 뽑기 제한을 우회할 수 있습니다.

### 3.0 공통 응답 — DailyRecommendation
```jsonc
{
  "success": true,
  "data": {
    "date": "2026-11-13",
    "picks": [                                   // 받은 순서. 안 받았으면 []
      { "pick": "FIRST",  "myTrack": { /* TrackInfo */ }, "todayTrack": { /* TrackInfo */ } },
      { "pick": "SECOND", "myTrack": null,               "todayTrack": { /* TrackInfo */ } }
    ],
    "rerollRemaining": 0,                        // 남은 다시 뽑기 (0 또는 1)
    "recorded": false                            // 이 날 기록을 저장했는지
  }
}
```
- `myTrack`은 **그 곡을 받을 때** 보낸 나의 음악입니다. 다시 뽑을 때 나의 음악을 바꿨다면 두 곡의 `myTrack`이 다릅니다.

### 3.1 그날 상태 조회
`GET /api/v1/recommendations/{date}`  · 인증 필요 — **200** + 3.0. 받은 적 없으면 `picks: []`.

앱을 열 때 오늘(0.6) 날짜로 불러 어느 화면(S4·S5·S6·S7)을 띄울지 정합니다.

### 3.2 오늘의 곡 받기
`POST /api/v1/recommendations/{date}`  · 인증 필요

```jsonc
// Request
{
  "mood": "평온",          // 필수
  "weather": "비",          // 필수
  "myTrack": {              // 선택 — 나의 음악 (검색 결과 TrackInfo 그대로)
    "name": "밤편지", "artist": "아이유", "album": "...", "artworkUrl": "...", "previewUrl": "..."
  },
  "taste": {                // 선택 — 좋아하는 장르·가수. 곡을 고르는 데만 쓰고 저장하지 않습니다
    "genres": ["인디", "R&B"],   // 최대 20개. 모르는 이름은 무시
    "artists": ["적재"]           // 최대 100명
  }
}
```
**Response 200** — 3.0.

- **이미 받았으면 새로 고르지 않고 처음 결과를 그대로 돌려줍니다.** 본문이 달라도 마찬가지입니다(재시도·앱 재시작 대비).
- 기록을 지운 날은 다시 받을 수 있습니다(2.5). 최근 14일 안에 받은 곡은 일기를 지웠어도 되도록 나오지 않습니다.

| 상황 | 응답 |
|---|---|
| `date`가 오늘(0.6)이 아님 | **400** `NOT_TODAY` |
| `mood`·`weather` 누락·잘못된 값 | **400** `VALIDATION_ERROR` |
| 이미 저장함 | **409** `DIARY_ALREADY_EXISTS` |
| 추천할 곡이 없음 | **503** `RECOMMENDATION_UNAVAILABLE` — 아무것도 남지 않으므로 그대로 재시도 |

### 3.3 다시 뽑기
`POST /api/v1/recommendations/{date}/reroll`  · 인증 필요 — 본문은 3.2와 같음("기분·날씨 바꿔서"면 바꾼 값, "그대로 뽑기"면 처음 값).

**Response 200** — 3.0 (`picks` 두 개, `rerollRemaining: 0`). 처음 곡과 **반드시 다른 곡**이 나옵니다.

- **이미 다시 뽑았으면 그 결과를 그대로 돌려줍니다**(응답을 놓친 재시도 대비).

| 상황 | 응답 |
|---|---|
| `date`가 오늘(0.6)이 아님 | **400** `NOT_TODAY` |
| 아직 받지 않음 | **409** `RECOMMENDATION_NOT_ISSUED` |
| 이미 저장함 | **409** `DIARY_ALREADY_EXISTS` |
| 기록을 지운 뒤 다시 받은 날이라 횟수가 없음 | **409** `REROLL_LIMIT_EXCEEDED` |
| 추천할 곡이 없음 | **503** `RECOMMENDATION_UNAVAILABLE` — 횟수는 줄지 않음 |

---

## 4. 음악 검색 (Track Search)

### 4.1 곡 검색 (iTunes 프록시)
`GET /api/v1/tracks/search?q={검색어}&limit=20`  · 인증 필요

| 파라미터 | 제약 |
|---|---|
| `q` | 필수, 공백만 있으면 안 됨, 최대 100자 — 위반 시 `VALIDATION_ERROR`(400) |
| `limit` | 선택(기본 20). 1~50 범위를 벗어나면 서버가 잘라서 처리 |

**Response 200**
```jsonc
{
  "success": true,
  "data": {
    "query": "아이유",
    "results": [
      { "name": "밤편지", "artist": "아이유", "album": "밤편지", "artworkUrl": "...", "previewUrl": "..." }
    ]
  }
}
```
> 검색 단계 결과는 아직 DB 미저장이라 `id` 없음. 일기 저장 시 서버가 `track`을 upsert.
> 한국 스토어를 먼저 찾고, 0건이면 미국 스토어에서 찾은 뒤 한국 스토어 표기(한글 제목·가수)로 바꿔 준다. 한국 스토어에 없는 곡은 미국 표기 그대로 나온다.
> 동일 검색어/limit 조합은(사용자 구분 없이) 하루 동안 캐시를 재사용한다(0건이거나 한글 표기를 못 받은 결과는 1분). 캐시는 서버 메모리에 있어 재시작하면 비워진다. 외부 API 장애 시 캐시가 있으면 stale 데이터를 반환해 지연 전파를 줄인다.
>
> **오류 응답**
> - `401 UNAUTHORIZED`: 인증 없음/토큰 무효
> - `429 RATE_LIMIT_EXCEEDED`: 사용자/IP 기준 요청 한도 초과
> - `502 EXTERNAL_API_ERROR`: 외부 API 일반 실패
> - `503 EXTERNAL_API_UNAVAILABLE`: 외부 API 장애 감지(회로 차단/동시호출 제한)
> - `504 EXTERNAL_API_TIMEOUT`: 외부 API 응답 지연

---

## 5. 통계 (Stats)

### 5.1 홈 통계
`GET /api/v1/stats`  · 인증 필요 — 홈 화면의 하드코딩 수치(10/8/3 등) 대체.

**Response 200**
```jsonc
{
  "success": true,
  "data": {
    "totalDiaries": 10,       // 전체 일기 수
    "totalMusic": 14,         // 기록에 담긴 곡 수 (MY + RECOMMENDED)
    "currentStreak": 3,       // 연속 작성 일수
    "todayWritten": false     // 오늘 일기 작성 여부
  }
}
```

정책:
- `totalMusic`은 **아카이브(2.6)에 보이는 개수와 같다.** 추천곡도 그날 기록의 일부로 함께 세므로
  `MY`만 세지 않는다. 일기 수가 아니라 **곡 연결 수**라서, 한 일기에 곡이 둘이면 2로 센다.
- 집계 범위는 **전체 기간**(all-time)이며 `month` 쿼리 파라미터는 받지 않는다.
- `todayWritten` 및 `currentStreak`의 "오늘"은 **새벽 4시(KST)에 바뀐다**(0.6).
- `currentStreak`는 최신 작성일이 오늘 또는 어제일 때만 시작되며, 월 경계를 넘어도 날짜가 연속이면 이어서 계산한다.

---

> **홈 화면 앨범 커버 출처**: 메인 화면의 "오늘의 곡" 커버는 `GET /diaries/{today}` 응답의 `todayTrack.artworkUrl`(없으면 `myTrack.artworkUrl`)을 사용한다. 오늘 일기가 없으면 404 → 빈 상태로 표시. 캘린더 커버는 `GET /diaries?month=`의 `coverArtworkUrl`. 커버 원본은 모두 `tracks.artwork_url`.

## 6. 구현 권장 순서

1. **일기 CRUD**(2장) — 인증 임시 우회로 먼저 붙여 프론트 더미를 실데이터로 교체 → 캘린더·통계 즉시 활성화
2. **JWT + 소셜 로그인**(1장) — 이후 모든 엔드포인트에 인증 적용
3. **추천 로직 서버 이전**(3장) — Last.fm 키 노출 문제 동시 해결
4. **검색·통계**(4·5장) — 프록시/집계 마무리

---

## 7. 앱스토어(iOS) 배포 요구사항 대응

| 요구사항 | 규정 | 대응 |
|---|---|---|
| 앱 내 계정 삭제 | Guideline 5.1.1 | `DELETE /auth/withdraw` (§1.5) + CASCADE 삭제 ✅ |
| Sign in with Apple | Guideline 4.8 | 카카오·네이버·구글 제공 → **Apple 로그인 필수 포함**. provider에 apple 있음. UI 동등 노출 ✅ |
| 개인정보 처리방침 + App Privacy 라벨 | 필수 | 일기 텍스트 외부 미전송 → 수집 최소화로 유리 |
| 음악 미리듣기·커버 사용 | iTunes 약관 | 미리듣기/커버 옆 **Apple Music 스토어 링크** 표기 |
