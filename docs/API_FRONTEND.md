# 뮤징 — 프론트 연동 API (구현 완료분: 일기 · 오늘의 곡)

> 지금 **실제로 동작하는** 엔드포인트만 정리. (전체 계획은 `API_SPEC.md`)
> Base URL: `http://localhost:8080` · 공통 프리픽스 `/api/v1`
> 인코딩: `application/json; charset=utf-8`

## 공통 규약

**응답은 항상 이 래퍼로 감싸집니다.**

```jsonc
// 성공
{ "success": true, "data": { /* 실제 데이터 */ } }
// 실패
{ "success": false, "error": { "code": "DIARY_NOT_FOUND", "message": "해당 날짜의 일기가 없습니다." } }
```

- 날짜: `date`는 `YYYY-MM-DD`, 타임스탬프는 ISO-8601(`2026-08-02T21:10:00`)
- **인증: 아직 없음.** 현재 개발용 고정 사용자로 동작하므로 토큰 불필요. (인증 붙으면 `Authorization: Bearer <token>` 추가 예정)
- 고정값(추천 요청에만 전송, 서버에 저장하지 않음):
  - `mood`: `기쁨` `우울` `슬픔` `화남` `평온` `보통` `답답` `모름`
  - `weather`: `맑음` `흐림` `비` `눈` `바람`

**TrackInfo 모델** (myTrack / todayTrack)

```jsonc
{
  "id": 12,            // 저장 후 서버가 부여 (요청 시엔 없어도 됨)
  "name": "밤편지",     // 필수
  "artist": "아이유",   // 필수
  "album": "밤편지",    // 선택
  "artworkUrl": "https://.../600x600.jpg",  // 선택
  "previewUrl": "https://.../preview.m4a"   // 선택
}
```

---

## 1. 월별 기록 조회 (캘린더)

`GET /api/v1/diaries?month=YYYY-MM`

기록 있는 날만 반환. 프론트에서 Set으로 변환해 캘린더 점 표시.

**응답 200**
```jsonc
{
  "success": true,
  "data": {
    "month": "2026-08",
    "days": [
      {
        "date": "2026-08-02",
        "hasMusic": true,                              // 직접 고른 곡(MY)이 있는지
        "coverArtworkUrl": "https://.../600x600.jpg"   // 추천곡 우선, 없으면 MY
      }
    ]
  }
}
```

---

## 2. 특정 날짜 일기 상세

`GET /api/v1/diaries/{date}`   예: `/api/v1/diaries/2026-08-02`

**응답 200**
```jsonc
{
  "success": true,
  "data": {
    "id": 101,
    "date": "2026-08-02",
    "myTrack": null,
    "todayTrack": { "id": 12, "name": "밤편지", "artist": "아이유", "album": null, "artworkUrl": null, "previewUrl": null },
    "createdAt": "2026-08-02T21:10:00",
    "updatedAt": "2026-08-02T21:10:00"
  }
}
```
없으면 **404** `DIARY_NOT_FOUND`.

---

## 3. 오늘의 곡 받기 · 다시 뽑기 · 저장

받은 곡은 서버가 기억합니다. 앱을 열 때 `GET`으로 오늘 상태를 불러 화면을 정하세요.

```
GET  /api/v1/recommendations/{오늘}         picks: [] → S4 / [FIRST] → S5 / [FIRST, SECOND] → S6 / recorded: true → S7
POST /api/v1/recommendations/{오늘}         받기 (이미 받았으면 같은 결과)
POST /api/v1/recommendations/{오늘}/reroll  다시 뽑기 (하루 1회, 이미 뽑았으면 같은 결과)
POST /api/v1/diaries                        {date, pick} — 고른 곡 저장
POST /api/v1/diaries/{오늘}/my-track        TrackInfo — 저장한 뒤 비어 있는 나의 음악 채우기 (오늘만, 한 번)
```

**받기·다시 뽑기 요청 바디**
```jsonc
{ "mood": "평온", "weather": "비", "myTrack": { "name": "밤편지", "artist": "아이유" } }  // myTrack은 선택
```

**응답 200**
```jsonc
{
  "success": true,
  "data": {
    "date": "2026-11-13",
    "picks": [
      { "pick": "FIRST",  "myTrack": { /* TrackInfo */ }, "todayTrack": { /* TrackInfo */ } },
      { "pick": "SECOND", "myTrack": null,               "todayTrack": { /* TrackInfo */ } }
    ],
    "rerollRemaining": 0,
    "recorded": false
  }
}
```

**저장 요청 바디** — 곡 정보는 보내지 않습니다. 서버가 받은 곡에서 가져옵니다.
```jsonc
{ "date": "2026-11-13", "pick": "FIRST" }   // FIRST | SECOND
```
**응답 201** — 2번과 동일한 상세 객체.

- 기분·날씨는 서버에 남지 않습니다. 앱을 다시 열었을 때 S5의 기분·날씨는 **기기에 저장한 값**으로 보여주세요.
- 받기·다시 뽑기는 **오늘만** 됩니다. **하루는 새벽 4시(KST)에 바뀌므로**, 앱이 보내는 오늘 날짜는 `현재 KST 시각 - 4시간`의 날짜여야 합니다. 예) 12/23 00:30 → `12-22`.
- 저장은 받은 곡이 있으면 04:00를 넘겨도 됩니다.
- `503 RECOMMENDATION_UNAVAILABLE`이면 아무것도 바뀌지 않았으니 그대로 다시 시도하면 됩니다(다시 뽑기 횟수도 그대로).

---

## 4. 일기 삭제

`DELETE /api/v1/diaries/{date}`

**응답 204** (본문 없음). 연결된 곡도 함께 정리. 없으면 **404** `DIARY_NOT_FOUND`.
지운 날은 다시 받을 수 있지만, 그날 다시 뽑기를 썼다면 다시 뽑기는 더 할 수 없습니다.

---

## 에러 코드

| HTTP | code | 의미 |
|---|---|---|
| 400 | `VALIDATION_ERROR` | 필수값 누락, 추천 요청의 잘못된 mood·weather |
| 404 | `DIARY_NOT_FOUND` | 해당 날짜 일기 없음 |
| 400 | `NOT_TODAY` | 오늘이 아닌 날짜로 받기·다시 뽑기 |
| 400 | `MY_TRACK_CLOSED` | 오늘이 아닌 날짜의 나의 음악 채우기 |
| 409 | `MY_TRACK_ALREADY_SET` | 나의 음악이 이미 있음 |
| 409 | `DIARY_ALREADY_EXISTS` | 같은 날짜에 이미 일기 있음 |
| 409 | `RECOMMENDATION_NOT_ISSUED` | 받지 않은 곡을 저장하거나, 받기 전에 다시 뽑기 |
| 409 | `REROLL_LIMIT_EXCEEDED` | 그날 다시 뽑기를 이미 씀 |
| 500 | `INTERNAL_ERROR` | 서버 오류 |
| 503 | `RECOMMENDATION_UNAVAILABLE` | 추천할 곡이 없음 — 재시도 |

## Flutter 연동 팁

- 응답 파싱: 먼저 `success` 확인 → true면 `data`, false면 `error.code`로 분기.
- 추천 요청의 `mood`/`weather`는 프론트의 고정 문자열과 **그대로** 일치(변환 불필요).
- 캘린더: `days`에 있는 날이 기록이 있는 날이다. `hasMusic`으로 직접 고른 곡을 구분하고, `coverArtworkUrl`로 앨범 커버를 보여준다.
- [이 곡으로]: 이미 있는 날짜면 409가 온다. 수정 API는 없으므로 저장된 기록을 보여준다.
