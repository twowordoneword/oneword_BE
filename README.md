# 한마디 — 백엔드

오늘의 기분과 날씨를 고르면 어울리는 노래 한 곡을 골라 주는 음악 일기 앱 **한마디**의 서버입니다.
(코드와 DB 이름에는 예전 이름인 `musing`이 남아 있습니다.)

## 하는 일
- **노래 추천** — 기분·날씨·계절을 감정 좌표(밝기·활기)로 바꾸고, 감정값이 가까운 곡을 고릅니다.
  하루에 한 번 받고, 한 번 다시 뽑을 수 있습니다. → [docs/ALGORITHM.md](docs/ALGORITHM.md)
- **기록** — 날짜마다 오늘의 음악과 나의 음악을 저장합니다. 하루는 새벽 4시에 바뀝니다.
- **곡 검색** — iTunes 검색 결과를 기억해 두고, 요청이 몰리거나 iTunes가 느릴 때를 막아 줍니다.
- **소셜 로그인** — 카카오·구글·애플·네이버의 토큰을 검증하고 자체 JWT를 발급합니다.

기분·날씨·한마디 글은 **사용자의 기기에만 저장**합니다. 서버는 추천할 때 기분과 날씨를 받아 쓰고
저장하지 않습니다.

## 기술
Java 21, Spring Boot 4.1, Spring Security, Spring Data JPA, Flyway, MySQL 8(로컬은 MariaDB도 가능),
JUnit 5, GitHub Actions

## API
모두 `/api/v1` 아래에 있습니다. 자세한 형식은 [docs/API_SPEC.md](docs/API_SPEC.md)를 보세요.

| 경로 | 하는 일 |
|---|---|
| `POST /auth/login` · `/auth/refresh` · `/auth/logout` | 소셜 로그인, 토큰 재발급, 로그아웃 |
| `GET /auth/me` · `DELETE /auth/withdraw` | 내 정보, 회원 탈퇴 |
| `GET /recommendations/{date}` · `POST /recommendations/{date}` | 그날의 추천 보기, 받기 |
| `POST /recommendations/{date}/reroll` | 다시 뽑기 (하루 한 번) |
| `GET /diaries` · `GET /diaries/{date}` · `POST /diaries` · `DELETE /diaries/{date}` | 월별 기록, 하루 기록, 저장, 삭제 |
| `POST /diaries/{date}/my-track` | 나의 음악 담기·바꾸기 (그날에만) |
| `GET /diaries/tracks` | 들려준 노래 모아 보기 |
| `GET /tracks/search` | 곡 검색 |
| `GET /stats` | 기록 통계 |
| `POST /admin/batch/{catalog,survey,chart,features}` | 후보 곡과 감정값 모으기 (관리자 토큰 필요) |

## 폴더
`src/main/java/com/example/musing_BE` 아래를 기능별로 나눴습니다.

| 폴더 | 내용 |
|---|---|
| `auth` · `security` · `user` | 로그인, 토큰, 사용자 |
| `recommendation` | 감정 좌표, 점수 계산, 하루 추천 상태 |
| `diary` · `stats` | 기록과 통계 |
| `track` | 곡 검색, 후보 곡·감정값 수집 배치 |
| `common` | 설정, 오류 처리, 날짜 기준 |

## 빠른 시작
Java 21과 Docker(또는 직접 설치한 MySQL/MariaDB)가 필요합니다.

```bash
docker compose up -d
cp .env.example .env          # 최초 1회, 값 채우기
set -a; source .env; set +a   # 환경변수 주입
./gradlew bootRun
```

새로 만든 DB에는 추천할 곡이 없습니다. 곡을 모아 둔 DB에서 옮기는 방법은
[docs/DEPLOY.md](docs/DEPLOY.md)의 "추천 후보 곡 넣기"를 보세요.

`.env`는 `.gitignore` 대상입니다. 환경변수를 주입하지 않고 실행하면
`app.auth.access-token-seconds` 바인딩 실패로 기동되지 않습니다.

## 테스트

테스트는 **전용 DB(`musing_test`)** 를 씁니다. 통합 테스트가 `users` 테이블을 통째로 비우기
때문에, 개발용 `musing`과 같은 DB를 쓰면 로그인해 둔 개발 계정이 테스트 한 번에 사라집니다.

로컬에 MySQL/MariaDB를 직접 설치해 쓰는 경우 **최초 1회** 아래를 실행하세요(관리자 계정 필요).

```sql
CREATE DATABASE IF NOT EXISTS musing_test CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
GRANT ALL PRIVILEGES ON musing_test.* TO 'musing'@'localhost';
FLUSH PRIVILEGES;
```

`docker compose up`으로 띄우면 `db/init`이 자동으로 만들어 줍니다(볼륨이 비어 있는 최초
기동에만 실행되므로, 이미 쓰던 볼륨이 있으면 위 SQL을 직접 실행하세요).

```bash
./gradlew test
```

`test` 프로필은 `build.gradle`에서 고정합니다. 접속 주소를 바꾸려면 `DB_URL`이 아니라
`TEST_DB_URL`을 쓰세요.

스키마는 Flyway가 빈 DB에 V1부터 적용합니다.

## 프로파일
- 기본값(프로파일 미지정): 운영 안전 설정(`ddl-auto=validate`, `sql.init.mode=never`)
- 로컬 개발: `SPRING_PROFILES_ACTIVE=local`
- 운영 실행 예시:
```bash
SPRING_PROFILES_ACTIVE=prod \
DB_URL='jdbc:mysql://localhost:3306/musing?serverTimezone=Asia/Seoul&characterEncoding=UTF-8' \
DB_USERNAME=... \
DB_PASSWORD=... \
CORS_ALLOWED_ORIGIN_PATTERNS=https://your-app.com \
APP_JWT_SECRET=... \
APP_ACCESS_TOKEN_SECONDS=1800 \
APP_REFRESH_TOKEN_SECONDS=1209600 \
GOOGLE_CLIENT_ID=... \
APPLE_CLIENT_ID=... \
KAKAO_CLIENT_ID=... \
NAVER_CLIENT_ID=... \
NAVER_CLIENT_SECRET=... \
./gradlew bootRun
```

운영 환경에서는 Flyway 마이그레이션 적용 후 `ddl-auto=validate`로 동작합니다.

EC2 배포 절차(이미지 빌드, nginx, 배포, 롤백, 스키마 점검)는 [docs/DEPLOY.md](docs/DEPLOY.md)를 참고하세요.

### 운영 설정 점검 (기동 시 자동)
`local`·`test`가 아닌 프로필(프로필 미지정 포함)로 띄우면 `ProductionConfigGuard`가 아래를 확인하고,
하나라도 어기면 **서버가 기동되지 않습니다.**

| 항목 | 조건 |
|---|---|
| `APP_JWT_SECRET` | 32바이트 이상, 저장소에 공개된 개발·테스트용 값 금지 |
| `APP_ACCESS_TOKEN_SECONDS` | 1~3600 (권장 1800 — 로그아웃·탈퇴 후에도 만료까지 유효하므로 짧게) |
| `CORS_ALLOWED_ORIGIN_PATTERNS` | 비어 있으면 안 됨, `*`·`https://*` 같은 전체 허용 금지 (`https://*.your-app.com`은 허용) |
| `ADMIN_TOKEN` | 설정한다면 32자 이상 (비워 두면 관리자 API가 항상 거부됨) |

시크릿 생성 예시:
```bash
openssl rand -base64 48
```

### 인증 환경변수
| 변수 | 설명 |
|---|---|
| `APP_JWT_SECRET` | 자체 JWT 서명 키. **32바이트 이상**, 절대 커밋 금지 |
| `APP_ACCESS_TOKEN_SECONDS` | 액세스 토큰 수명(초) |
| `APP_REFRESH_TOKEN_SECONDS` | 리프레시 토큰 수명(초) |
| `APPLE_TEAM_ID` / `APPLE_KEY_ID` / `APPLE_PRIVATE_KEY` | 애플로 가입한 사람이 탈퇴할 때 애플 연결을 끊는 키. 비우면 계정만 지운다 |
| `GOOGLE_CLIENT_ID` / `APPLE_CLIENT_ID` / `KAKAO_CLIENT_ID` | id_token의 `aud` 검증값. **콤마로 여러 개 등록 가능** |
| `NAVER_CLIENT_ID` / `NAVER_CLIENT_SECRET` | 네이버 인가 코드 교환용 |

> **비워 두면 그 제공자만 비활성화됩니다.** 서버는 정상 기동하고, 해당 제공자로 로그인하면
> `UNSUPPORTED_PROVIDER`(400)를 돌려줍니다. 키가 하나씩 들어오는 동안(애플은 유료 프로그램
> 가입 전, 네이버는 검수 전) 나머지 로그인이 막히지 않게 하기 위한 것입니다. 검증값 없이
> 통과시키는 일은 없으므로 안전성은 그대로입니다.
>
> 어떤 제공자가 켜져 있는지는 **기동 로그**에 찍힙니다 — 설정을 깜빡한 경우 바로 눈에 띕니다.
>
> ```
> 소셜 로그인 활성: [KAKAO, GOOGLE]
> 소셜 로그인 비활성(설정 없음): [NAVER, APPLE] — 의도한 것이 아니면 환경변수를 확인할 것
> ```
>
> 플랫폼마다 client id가 달라 `aud`도 달라집니다. 애플은 iOS 네이티브 로그인이면 앱의
> **Bundle ID**, 웹·안드로이드면 **Services ID**입니다. 카카오는 SDK 초기화에 쓴
> **네이티브 앱 키**가 `aud`가 되고, 구글은 `serverClientId`를 지정해도 플랫폼에 따라
> **웹 클라이언트 ID** 또는 **iOS 클라이언트 ID**가 `aud`로 올 수 있으니 둘 다 등록하세요.
>
> ```
> APPLE_CLIENT_ID=com.twowordoneword.hanmadi
> GOOGLE_CLIENT_ID=<웹 클라이언트 ID>,<iOS 클라이언트 ID>
> ```
>
> 이 값들은 **"우리 앱에 발급된 소셜 자격증명인가"를 확인하는 값**입니다. 확인 없이 통과시키면
> 제3자가 자기 앱에서 모은 토큰으로 남의 계정에 로그인할 수 있습니다.

## DB 변경 규칙 (Flyway)
- 신규 스키마 변경은 **반드시** `src/main/resources/db/migration`에 버전 파일로 추가합니다.
- 파일명 규칙: `V{version}__{description}.sql` (예: `V6__add_user_status.sql`)
- 엔티티 변경을 먼저 배포하지 말고, 마이그레이션을 포함한 상태로 배포합니다.
- 애플리케이션은 모든 프로파일(local/test/prod)에서 `ddl-auto=validate`로 동작하며, 스키마 생성/변경은 Flyway만 담당합니다.

## 문서
| 문서 | 내용 |
|---|---|
| [API_SPEC](docs/API_SPEC.md) · [API_FRONTEND](docs/API_FRONTEND.md) | API 형식, 앱에서 쓰는 방법 |
| [ALGORITHM](docs/ALGORITHM.md) | 추천이 곡을 고르는 과정 |
| [ERD](docs/ERD.md) | 표 구조 |
| [DESIGN_DECISIONS](docs/DESIGN_DECISIONS.md) | 왜 이렇게 만들었는지 |
| [DEPLOY](docs/DEPLOY.md) | 운영 배포 |

앱(Flutter)은 [oneword_FE](https://github.com/twowordoneword/oneword_FE)에 있습니다.
