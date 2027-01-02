# 추천 알고리즘 총정리

> 뮤징이 "오늘의 곡"을 고르는 전체 과정. 설계 배경은 `RECOMMENDATION.md`,
> 구현 스펙은 `RECOMMENDATION_STAGE2.md`, 이 문서는 **한눈에 보는 요약**이다.
>
> *코드 기준: 2026-10. 인증 도입 반영분 포함.*

---

## 0. 한 줄 요약

**기분·날씨·계절을 감정 좌표로 바꾸고, 미리 수집·분석해 둔 곡 중에서 그 좌표에 가장 가까운 곡을 고른다.**

```
[배치] 곡 수집 → 감정값 채우기 → tracks에 적재
[요청] 목표 좌표 계산 → DB 조회 → seed 언어권 필터 → 점수 정렬 → 상위 30곡 중 1곡
```

세 가지 원칙으로 굴러간다.

| 원칙 | 내용 |
|---|---|
| 요청 경로에 외부 API 없음 | iTunes·FreqBlog 호출은 전부 배치 시점으로 밀어냈다. 추천은 DB만 읽는다 |
| 항상 곡을 준다 | 감정값이 없으면 랜덤 폴백. 배치가 안 돌았어도 앱은 동작한다 |
| 곡당 1회만 분석 | 감정값은 변하지 않으므로 영구 캐시. 그래서 무료 티어로 운영된다 |

---

## 1. 배치 ① — 후보 풀 수집

`POST /api/v1/admin/batch/catalog` · `POST /api/v1/admin/batch/chart` · `POST /api/v1/admin/batch/survey`

### 1.1 아티스트를 모은다

핵심 아이디어는 **차트를 곡 목록이 아니라 아티스트 발굴 목록으로 쓰는 것**이다.
인기 top 100만 담으면 다 아는 노래뿐이라 추천의 의미가 약하다.

| 소스 | 방법 | origin |
|---|---|---|
| **Apple 차트** | `rss.marketingtools.apple.com/api/v2/{kr\|us}/music/most-played/100/songs.json` → `artistId` 추출 | `CHART` |
| **설문** | `"김광석 - 서른 즈음에"` → 파싱 → 곡 검색으로 `artistId` 특정 | `SURVEY` |
| **확인한 가수 목록** | `docs/catalog_artists.json`의 애플 가수 번호 → 미국 스토어 검색(많이 듣는 순) → 한국 스토어에서 한글 제목 | `SURVEY` |
| **사용자** | 일기에 곡을 붙이면 자동 유입 | `USER` |

> **설문에서 곡명까지 쓰는 이유** — 가수 이름만으로 검색하면 동명이인이 잡힌다.
> 실측에서 "김광석"이 포크 가수가 아니라 **국악 연주자**로 해석됐다.
> `"김광석 서른 즈음에"`로 곡을 찾아 그 곡의 `artistId`를 쓰면 정확히 좁혀진다.
> 곡명이 없거나 못 찾으면 이름 검색으로 폴백한다.

### 1.2 카탈로그를 펼친다

```
GET itunes.apple.com/lookup?id={artistId}&entity=song&limit=N
```

아티스트 1명 → 곡 N개. 여기서 후보가 수십 배로 불어나고, **대부분이 타이틀곡이 아닌 수록곡**이라
"다 아는 노래" 문제가 풀린다. 응답 첫 항목은 아티스트 정보이므로 걸러낸다.

### 1.3 거른다 — `TrackFilter`

| 제외 조건 | 이유 |
|---|---|
| `previewUrl` 없음 | 감정값 분석도, 앱 내 재생도 불가능 |
| 앨범명에 `DJ Mix` | 클럽 믹스 모음집 |
| 장르가 `낭송`, 곡명이 `Skit`·`Intro` 등 | 앨범 설명 음성이나 콩트. 노래가 아니다 |
| 곡명에 `(Live)` `(Inst.)` `(250 Remix)` `(Remix)` `(Remastered)` 등 | 파생 버전. 같은 곡이 여러 개 쌓여 다양성을 깎는다 |

### 1.4 저장

`tracks` 유니크 키는 `(name, artist)`. 있으면 빈 칸만 채우고 없으면 새로 넣는다.
**`origin`은 최초 유입 경로를 보존**한다 — 사용자가 먼저 붙인 곡을 배치가 덮어쓰지 않는다.

저장 경로가 둘로 나뉜다.

| 경로 | 담당 | 트랜잭션 |
|---|---|---|
| 배치 수집 (차트·설문) | `TrackUpsertService` ← `TrackCollector` | 곡 단위로 끊고, 충돌 시 1회 재시도 |
| 일기에서 유입 | `TrackResolver` | **호출부(일기) 트랜잭션에 합류** |

> `TrackResolver`가 별도 트랜잭션을 쓰지 않는 이유가 있다. 곡을 먼저 커밋하면 바깥(일기)
> 트랜잭션이 그 행을 FK로 참조하게 되는데, MariaDB가 자기 읽기 시점보다 나중에 생긴 부모 행이라며
> `Record has changed since last read in table 'diary_tracks'`로 INSERT를 거절한다.
> 재현되는 실패라, 드물게 일어나는 경쟁보다 나쁘다고 보고 합류시켰다. (§4-8 참고)

| 컬럼 | 채우는 값 |
|---|---|
| `origin` | `CHART` / `SURVEY` / `USER` |
| `is_korean` | 가수 목록의 값. 모르는 가수는 아티스트명에 한글이 있는지로 짐작 (`KoreanArtistResolver`) |
| `genre` | iTunes `primaryGenreName` |
| `english_name`, `english_artist` | 미국 스토어의 표기. 가수 목록 수집만 채운다. 앱에는 내보내지 않는다 |
| `valence` 등 | **아직 비어 있음** → 배치 ②가 채운다 |

> ⚠️ iTunes 분당 약 20콜 제한 → 호출 사이 3초 대기. 아티스트 160명이면 8~10분.

---

## 2. 배치 ② — 감정값 채우기

`POST /api/v1/admin/batch/features`

### 2.1 대상은 규칙 한 줄

```sql
SELECT * FROM tracks
 WHERE valence IS NULL AND preview_url IS NOT NULL
   AND (features_retry_after IS NULL OR features_retry_after <= NOW())
 ORDER BY CASE WHEN origin = 'USER' OR (일기에 나의 음악으로 담긴 곡) THEN 0 ELSE 1 END,
          CASE WHEN is_korean = FALSE THEN 0 ELSE 1 END, id
 LIMIT 200
```

**대상은 출처를 구분하지 않는다.** 차트든 설문이든 사용자가 붙인 곡이든 같은 방법으로 채운다. 순서만 다르다.
**사용자가 고른 곡이 가장 먼저다.** 늦게 들어온 곡이라 번호순으로는 늘 맨 뒤로 밀리기 때문이다.
**그다음은 해외 곡이다.** seed가 해외 가수면 해외 곡만 후보가 되는데, 채워진 해외 곡이 적으면 같은 곡만 추천되기 때문이다.
`LIMIT`은 무료 할당량(월 1,000건)을 넘지 않기 위한 실행당 상한이다.

### 2.2 조회

```
GET api.freqblog.com/lookup?track={name}&artist={artist}&wait=0
    X-Api-Key: {키}
→ { valence, energy, acousticness, bpm, ... 43개 필드 }
```

우리가 쓰는 건 4개다. **`energy`가 우리 좌표계의 arousal(활기)에 대응**한다.

### 2.3 백필 — 카탈로그에 없는 곡

```
1차 조회 → 202 → FreqBlog이 뒤에서 분석 시작(약 15초)
같은 배치에서 20초 뒤 2차 조회 → 값 수신 (아직이면 다음 배치에서)
한글 제목으로 없음(404) → 미국 스토어의 표기로 한 번 더 (야생화 → Wild Flower / Park Hyo Shin)
그래도 없음 → 알려 준 날짜(보통 7일)까지 대기열에서 뺀다
```

> FreqBlog 문서 기준, 처음 보는 곡도 **할당량 1건**만 든다. 분석 중에 다시 묻는 호출과 404는 무료다.
> 무료 월 1,000건이면 한 달에 새 곡 약 1,000곡까지 채울 수 있다.

`429`(할당량·동시성 초과)를 만나면 즉시 중단하고 다음 실행에서 이어간다.

### 2.4 자동 실행

`FREQBLOG_AUTO_ENABLED=true`인 서버는 **매일 새벽 3시 30분**에 이 배치를 돌린다(`FeatureFillScheduler`).
할당량을 다 쓴 날부터는 첫 `429`에서 멈추고, 다음 달에 할당량이 차면 남은 곡부터 이어진다.
같은 키를 쓰는 서버가 둘이면 할당량을 나눠 쓰므로 운영 서버에서만 켠다.

---

## 3. 추천 — `POST /api/v1/recommendations/{date}` (받기) · `/{date}/reroll` (다시 뽑기)

### 3.1 목표 감정 좌표

모든 기분과 곡을 **valence(밝기)·arousal(활기) 2축**으로 표현한다.

```
conceptual = 기분 좌표 + 날씨Δ + 계절Δ      (각 축 0~1 클램프)
target     = calibrate(conceptual)          ← 실제 분포로 보정
```

**기분 좌표**

| 기분 | valence | arousal | | 기분 | valence | arousal |
|---|---|---|---|---|---|---|
| 기쁨 | 0.90 | 0.75 | | 답답 | 0.30 | 0.60 |
| 평온 | 0.70 | 0.25 | | 화남 | 0.20 | 0.85 |
| 보통·모름 | 0.50 | 0.50 | | 우울 | 0.20 | 0.30 |
| | | | | 슬픔 | 0.15 | 0.25 |

**날씨 보정**

| 날씨 | Δvalence | Δarousal | | 계절 | 보정 |
|---|---|---|---|---|---|
| 맑음 | +0.10 | +0.05 | | 봄(3~5) | valence +0.05 |
| 바람 | 0.00 | +0.05 | | 여름(6~8) | arousal +0.05 |
| 흐림 | −0.10 | −0.05 | | 가을(9~11) | valence −0.05 |
| 눈 | −0.05 | −0.10 | | 겨울(12~2) | arousal −0.05 |
| 비 | −0.15 | −0.10 | | | |

### 3.2 좌표 보정 — `EmotionCalibrator`

기분 좌표는 0~1 전체를 쓴다는 전제로 정했는데, **실제 모델이 내놓는 valence는 훨씬 좁다.**

> **실측 (2026-08-07, 곡 371개)** — valence `0.25 ~ 0.71` · energy `0.06 ~ 1.00`

```
개념 좌표:  슬픔 0.15 ── 우울 0.20 ──────────── 기쁨 0.90
실제 곡들:            [0.25 ═══════════ 0.71]
                                          ↑ 기쁨 0.90은 도달 불가였다
```

두 가지 문제가 있었다.

- 슬픔·우울이 똑같이 "가장 어두운 곡"을 고른다
- **기쁨 목표가 모든 곡보다 위에 있어** 사실상 "가장 밝은 곡" 하나만 반복된다

그래서 목표 좌표를 관측 구간으로 **선형 재매핑**한다.

```
valence: 0~1 → 0.25 ~ 0.71      슬픔 0.15 → 0.319
arousal: 0~1 → 0.06 ~ 1.00      기쁨 0.90 → 0.664   ← 곡 최댓값(0.71) 아래로 들어옴
```

보정 후 8개 기분 위치:

| 기분 | 보정 좌표 | | 기분 | 보정 좌표 |
|---|---|---|---|---|
| 기쁨 | (0.664, 0.765) | | 화남 | (0.342, 0.859) |
| 평온 | (0.572, 0.295) | | 우울 | (0.342, 0.342) |
| 보통 | (0.480, 0.530) | | 슬픔 | (0.319, 0.295) |
| 답답 | (0.388, 0.624) | | | |

> 보정값은 곡이 크게 늘면 다시 재야 한다.
> `SELECT MIN(valence), MAX(valence), MIN(energy), MAX(energy) FROM tracks WHERE valence IS NOT NULL;`

### 3.3 후보 조회 — 외부 호출 없음

```
findScorable()    valence·energy 있는 곡
  └ 비었으면 findPlayable()   previewUrl 있는 곡 전체  ← 랜덤 폴백
    └ 그것도 비었으면 → track: null
```

### 3.4 seed 언어권으로 좁히기

seed 아티스트가 **한국 가수면 한국 곡만, 해외 가수면 해외 곡만** 남긴다.

```
seed "리도어"(한글) → 한국 곡만 후보
seed "Drake"(영문)  → 해외 곡만 후보
seed 없음           → 전체 후보
```

언어가 섞이면 듣는 흐름이 끊긴다 — 리도어를 적었는데 드레이크가 나오면 어색하다.
**가산점(−0.03)만으로는 감정 거리에 밀려 효과가 없어서 후보 단계에서 좁힌다.**
좁힌 결과가 비면 포기하고 전체를 쓴다(곡은 반드시 준다).

> ⚠️ 판별은 아티스트명의 한글 포함 여부라, `BTS`·`NewJeans`처럼 **영문 표기 K-Pop은 "해외"로 분류**된다.
> `genre`를 함께 보면 개선할 수 있다.

### 3.5 최근에 받은 곡 제외

`received_tracks`에서 최근 **14일** 안에 받은 곡을 뺀다. 받기·다시 뽑기로 곡을 줄 때마다 적으므로
**일기를 지운 곡, 다시 뽑기에서 고르지 않은 곡도 빠진다.** 기간이 지난 줄은 다음에 곡을 받을 때 지운다.

전부 빠져버리면 **받은 지 오래된 절반**에서 고른다 — 곡은 반드시 줘야 하지만, 방금 받은 곡이 바로 또
나오지는 않게 한다. 해외 곡처럼 후보가 적을 때 걸린다.

> 전에는 저장된 일기(`diary_tracks`)만 봤다. 그래서 일기를 지우고 같은 기분·날씨로 다시 받으면
> 시드도 후보도 그대로라 같은 곡이 나왔다.

> 인증 전에는 `DEV_USER_ID = 1L`을 박아 둬서 접속자 전원이 같은 이력을 공유했다.
> 지금은 `CurrentUserProvider`가 주는 실제 사용자 id를 쓴다.

### 3.6 점수 계산 — 낮을수록 좋다

```
score = 1.0 × (곡.valence − target.valence)²
      + 1.0 × (곡.energy  − target.arousal)²
      + [날씨가 비] 0.5 × (1 − 곡.acousticness)²
      − 나의 음악·한국곡 가산점
```

| 가산점 | 값 | 비고 |
|---|---|---|
| seed 아티스트 일치 | −0.15 | seed는 후보를 **좁히지 않고** 점수만 깎는다(취향 감옥 방지) |
| seed 장르 일치 | −0.05 | |
| 한국 곡 | −0.03 | 동점 처리용. 0.12는 감정 매칭을 압도해서 낮췄다 |

> 가산점 `b`는 "한 축에서 `√b` 만큼 벗어나도 이긴다"는 뜻이다.
> 0.12면 35% 벗어난 한국 곡이 좌표가 정확한 해외 곡을 이겨버린다.

### 3.7 선택 — 같은 조건이면 같은 곡

```
seed  = FNV-1a("userId|date|mood|weather")
index = seed mod min(30, 후보수)
```

- 같은 사람 · 같은 날 · **같은 조건** · 같은 후보 → 항상 같은 곡. 곡을 받으면 그 곡이 후보에서 빠지므로(3.5),
  일기를 지우고 다시 받으면 다른 곡이 나온다
- 기분이나 날씨를 **바꾸면** → 다른 곡
- 사람이 다르면 → 다른 곡 (`userId`가 시드에 들어간다)
- 다시 뽑기는 시드 끝에 `|reroll`을 붙이고 처음 곡을 후보에서 반드시 뺀다 → 같은 조건이어도 다른 곡
- 받은 곡은 `daily_recommendations`에 저장한다(와이어프레임 v2의 "다시 뽑기 하루 1회"·"앱 재시작 후 유지").
  이 선택기는 상태를 갖지 않고, 저장은 `DailyRecommendationService`가 한다. 기분·날씨는 저장하지 않는다

> `Objects.hash()`를 쓰지 않은 이유: **enum의 hashCode는 객체 주소 기반이라 JVM을 재시작하면 값이 바뀐다.**
> 서버를 껐다 켤 때마다 같은 조건인데 다른 곡이 나오게 된다. FNV-1a는 어디서 돌리든 같은 값을 낸다.

> **K를 30으로 잡은 이유**: 같은 계절에 같은 기분·날씨가 반복되면 상위 목록도 같아진다.
> K가 작으면 그 몇 곡만 돌려막게 되므로 넓게 잡아 한 달 이상 반복돼도 곡이 겹치지 않게 한다.

### 3.8 취향(좋아하는 장르·가수) 섞기

앱이 요청에 `taste`를 실어 보내면, **기분에 가까운 120곡 안에서** 좋아하는 가수의 곡을 5곡, 장르의 곡을
10곡까지 추린다. 열 번 중 네 번까지는 여기서 고르고 나머지는 3.7 그대로 고른다.
추린 곡이 5곡보다 적으면 비율도 그만큼 줄인다(1곡이면 8%). 저장하지 않는다.

점수에 가산점으로 넣지 않는 이유: 점수는 거리의 제곱이라 상위 30곡의 경계가 0.001~0.03밖에 안 된다.
가산점을 주면 기분과 상관없이 그 가수의 곡으로 가득 찬다.

> ⚠️ **발라드는 반영되지 않고 댄스는 거의 반영되지 않는다.** iTunes 장르가 대부분 `K-Pop` 하나라 구분할 수 없다.

---

## 4. 알려진 한계

| # | 한계 | 대응 |
|---|---|---|
| 1 | **valence 정확도가 낮다** (연구 기준 R² 0.3~0.5) — 가사를 못 들어서 "신나는 반주 + 이별 가사"를 밝은 곡으로 본다 | 순서만 필요하므로 극단은 쓸 만하다. 2차 설문으로 검증 |
| 2 | **슬픔(0.319, 0.295) ↔ 우울(0.342, 0.342) 거리 0.052** — 사실상 같은 추천이 나온다 | 좌표 자체를 벌려야 한다 |
| 3 | 보정 구간 0.25~0.71은 **곡 371개 기준** | 풀이 크게 늘면 재측정 후 설정 갱신 |
| 4 | `Jay-Z` 같은 하이픈 이름은 파싱이 잘못 나뉜다 | 이름 검색 폴백으로 대개 복구. 국내 설문에선 드물어 감수 |
| 5 | **기분 좌표 8개는 전부 추측값** | 기분별 설문(§`SURVEY_DRAFT.md` §11)으로 측정값 교체 예정 |
| 6 | arousal이 1.00에 닿는 곡이 있다(포화 가능성) | 분포를 더 모아 확인 |
| 7 | 영문 표기 K-Pop(`BTS`·`NewJeans`)이 "해외"로 분류된다 | `genre`를 보조 신호로 쓰면 개선 가능 |
| 8 | **일기 유입 경로의 곡 저장 경쟁이 처리되지 않는다** — `TrackResolver`는 조회 후 저장 사이에 다른 요청이 끼어들면 유니크 제약에 걸린다 | 곡 upsert를 단일 문장(`INSERT ... ON DUPLICATE KEY UPDATE`)으로 바꾸는 후속 작업 필요. 배치 경로는 `TrackCollector`가 재시도로 처리 중 |

---

## 5. 설정 한눈에

```yaml
musing:
  chart:
    enabled: false            # 자동 실행 스위치(수동 트리거는 항상 가능)
    storefronts: kr,us
    limit: 100                # Apple RSS 상한
    songs-per-artist: 50      # 풀 크기·소요 시간 조절
    request-delay-ms: 3000    # iTunes 분당 20콜 대응
  freqblog:
    api-key: ${FREQBLOG_API_KEY:}   # 커밋 금지
    enabled: ${FREQBLOG_AUTO_ENABLED:false}  # 매일 자동 실행 스위치(수동 트리거는 항상 가능)
    cron: "0 30 3 * * *"
    max-per-run: 200          # 무료 월 1,000건 보호
  recommendation:
    calibrate: true           # 좌표 보정 on/off
    valence-min: 0.25         # 실측(곡 371개)
    valence-max: 0.71
    arousal-min: 0.06
    arousal-max: 1.00
    match-seed-language: true # seed가 한국 곡이면 한국 곡만 후보
    weight-valence: 1.0
    weight-arousal: 1.0
    weight-acoustic-rain: 0.5
    bonus-same-artist: 0.15
    bonus-same-genre: 0.05
    bonus-korean: 0.03
    top-k: 30
    exclude-recent-days: 14
```

---

## 6. 관련 파일

| 역할 | 클래스 | 위치 |
|---|---|---|
| 기분·날씨·계절 → 좌표 | `MoodWeatherSeasonMapper`, `EmotionPoint` | `recommendation/domain` |
| 좌표를 실제 분포로 보정 | `EmotionCalibrator` | `recommendation/domain` |
| 점수 계산 | `TrackScorer`, `ScoringWeights` | `recommendation/domain` |
| 같은 조건 = 같은 곡 | `DeterministicPicker` | `recommendation/domain` |
| 추천 본체 | `RecommendationService` | `recommendation/service` |
| 후보 조회 | `TrackRepository`, `CandidateTrack` | `track/repository`, `recommendation/dto` |
| 차트 수집 | `AppleChartClient`, `ChartCollectService`, `ChartCollectScheduler` | `track/client`, `track/batch` |
| 설문 수집 | `SurveyEntry`, `SurveyCollectService` | `track/domain`, `track/batch` |
| 후보 필터 | `TrackFilter`, `KoreanText` | `track/domain` |
| 감정값 조회 | `FreqBlogClient`, `FeatureFillService`, `FeatureFillScheduler` | `track/client`, `track/batch` |
| 저장 (배치) | `TrackCollector` → `TrackUpsertService`, `TrackFeatureWriter` | `track/batch` |
| 저장 (일기 유입) | `TrackResolver` | `track/service` |
| 배치 트리거 | `AdminBatchController` | `track/controller` |

**공통 유틸**

| 역할 | 클래스 |
|---|---|
| 외부 API용 `RestClient` 생성 (타임아웃 일괄) | `common/http/RestClients` |
| 호출 간격 대기 (`InterruptedException` 처리 포함) | `common/util/Throttle` |
