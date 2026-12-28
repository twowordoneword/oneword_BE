# 운영 배포 (EC2 한 대)

```
GitHub (Actions에서 직접 실행) ─▶ Deploy 워크플로   ※ 서버 준비 뒤에는 main 푸시로 자동 실행
                                 ├─ 이미지 빌드 → GHCR (ghcr.io/twowordoneword/oneword_be:<sha>)
                                 └─ SSH로 EC2 접속 → docker compose pull/up → 기동 확인(실패 시 직전 이미지로 롤백)

EC2 한 대 ── nginx(80/443, TLS·요청 제한) ──▶ app(127.0.0.1:8080) ──▶ db(MySQL, 밖에서 접속 불가)
```

사용자가 적은 동안에는 DB도 같은 서버에 둔다. 비용이 적고 구조가 단순하다.
대신 서버가 고장 나면 DB도 함께 멈추므로 백업을 서버 밖에 둬야 한다. 사용자가 늘면 DB를 RDS로 분리한다.

| 파일 | 역할 |
|---|---|
| `Dockerfile` | JDK 21로 빌드, JRE 이미지에서 비루트 사용자로 실행 |
| `deploy/docker-compose.prod.yml` | 운영 실행 정의 (nginx + app + db) |
| `deploy/nginx/templates/default.conf.template` | HTTPS, 로그인 요청 제한, 관리자 API 외부 차단 |
| `deploy/.env.prod.example` | 서버 `.env` 양식 |
| `deploy/backup-db.sh` | DB 백업 (매일 cron) |
| `deploy/schema-check.sql` | 운영 DB 스키마 드리프트 점검 |
| `deploy/export-tracks.sql` | 추천 후보 곡과 감정값을 운영 DB로 옮길 INSERT 문 생성 |
| `.github/workflows/deploy.yml` | 배포 (지금은 수동 실행, 서버 준비 뒤 자동으로 전환) |

---

## 1회 준비

순서대로 하면 된다. AWS 화면의 이름은 바뀔 수 있다.

### 1. AWS 계정
1. 가입한 뒤 루트 계정에 **MFA(2단계 인증)** 를 켠다.
2. **Billing → Budgets**에서 월 예산을 만들고 메일 알림을 받는다. 알림일 뿐 요금을 막아 주지는 않는다.
3. 오른쪽 위 리전을 **서울(ap-northeast-2)** 로 바꾼다.

### 2. EC2 만들기
| 항목 | 값 |
|---|---|
| 이미지 | Ubuntu 24.04 LTS, **64비트 x86** (배포 이미지가 x86이라 ARM인 t4g는 안 된다) |
| 유형 | `t3.small` (메모리 2GB) |
| 키 페어 | 새로 만들고 `.pem` 파일을 안전한 곳에 보관. 저장소에 넣지 않는다 |
| 스토리지 | gp3 20GB, **암호화 켜기** |

보안 그룹 인바운드 규칙은 이 세 개만 둔다.

| 포트 | 열어 줄 곳 | 이유 |
|---|---|---|
| 22 (SSH) | 어디서나 | GitHub Actions는 주소가 계속 바뀌어 한 곳으로 묶을 수 없다. 대신 키로만 로그인한다(Ubuntu 기본값) |
| 80 (HTTP) | 어디서나 | HTTPS로 넘겨 주고, 인증서를 갱신할 때 쓴다 |
| 443 (HTTPS) | 어디서나 | 앱이 접속한다 |

**8080(앱)과 3306(DB)은 열지 않는다.**

그다음 **탄력적 IP**를 만들어 이 서버에 연결한다. 없으면 서버를 껐다 켤 때마다 주소가 바뀐다.

### 3. 도메인
도메인을 사고 A 레코드(예: `api.example.com`)를 탄력적 IP로 향하게 한다.
`dig +short api.example.com`에 그 주소가 나오면 된다.

### 4. 서버 설정
```bash
ssh -i <키 파일>.pem ubuntu@<탄력적 IP>
```
접속한 뒤:
```bash
sudo timedatectl set-timezone Asia/Seoul

# 메모리가 모자랄 때 서버가 멈추지 않도록 디스크 2GB를 예비로 쓴다
sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab

# Docker + compose 플러그인
curl -fsSL https://get.docker.com | sh
sudo usermod -aG docker $USER   # 나갔다가 다시 접속해야 적용된다
```
다시 접속해서:
```bash
mkdir -p ~/musing/certbot-www && cd ~/musing
nano .env && chmod 600 .env     # deploy/.env.prod.example 내용을 붙여 넣고 값 채우기
```

`.env`에 넣을 비밀값은 서버에서 만든다.
```bash
openssl rand -hex 24      # DB_PASSWORD
openssl rand -base64 48   # APP_JWT_SECRET
openssl rand -hex 32      # ADMIN_TOKEN
```

### 5. HTTPS 인증서
nginx가 뜨기 전에 한 번 받는다. 80 포트가 비어 있어야 한다.
```bash
sudo apt-get update && sudo apt-get install -y certbot
sudo certbot certonly --standalone -d <도메인> --agree-tos -m <이메일> --non-interactive
```
이 방식은 갱신 때도 80 포트를 비워야 하므로, **첫 배포로 nginx가 뜬 뒤** webroot 방식으로 한 번 다시 받는다.
설정이 저장돼 이후에는 certbot이 nginx를 멈추지 않고 자동으로 갱신한다.
```bash
sudo certbot certonly --webroot -w /home/$USER/musing/certbot-www -d <도메인> --force-renewal \
  --deploy-hook "docker compose -f /home/$USER/musing/docker-compose.prod.yml exec -T nginx nginx -s reload"
```

### 6. GitHub
배포할 때만 쓰는 SSH 키를 내 컴퓨터에서 따로 만든다.
```bash
ssh-keygen -t ed25519 -f ~/.ssh/musing-deploy -N ""
ssh -i <키 파일>.pem ubuntu@<탄력적 IP> 'cat >> ~/.ssh/authorized_keys' < ~/.ssh/musing-deploy.pub
```

저장소의 **Settings → Environments → `production`** 을 만들고 시크릿 3개를 넣는다. 승인자를 지정하면 배포 전에 승인을 받는다.

| 시크릿 | 값 |
|---|---|
| `EC2_HOST` | 탄력적 IP |
| `EC2_USER` | `ubuntu` |
| `EC2_SSH_KEY` | `~/.ssh/musing-deploy` 파일의 내용 전체 (`.pub`가 아닌 쪽) |

이미지 pull은 워크플로가 실행 중에만 유효한 `GITHUB_TOKEN`으로 로그인하므로 서버에 GHCR 토큰을 저장할 필요가 없다.

---

## 배포

- **수동(지금)** — Actions → Deploy → Run workflow.
- **자동** — 서버와 시크릿을 준비하고 수동 배포가 한 번 성공한 뒤, `deploy.yml`의 `workflow_run` 주석을 풀면 `main` 머지 → CI 통과 → Deploy 순으로 실행된다.

배포 스크립트는 `GET /api/v1/auth/me`가 401을 돌려줄 때까지 최대 90초 기다린다. 응답이 없으면 앱 로그를 출력하고
**직전 이미지(`~/musing/.deployed-image`)로 자동 롤백**한 뒤 워크플로를 실패로 끝낸다.
운영 설정이 규칙을 어기면 `ProductionConfigGuard`가 기동을 막으므로 이 단계에서 드러난다 (README "운영 설정 점검").

### 첫 배포 뒤: 추천 후보 곡 넣기
새 DB에는 표만 있고 곡이 없어서 이 단계를 건너뛰면 추천할 노래가 없다.
곡마다의 감정값(valence·energy 등)은 `tracks` 표에 있으므로, 이미 모아 둔 DB에서 뽑아 옮긴다.
추천 공식의 가중치는 `application.yaml`에 있어 따로 옮기지 않는다.

```bash
# 1) 곡을 모아 둔 컴퓨터에서 (사용자가 고른 곡은 빠진다)
mysql --default-character-set=utf8mb4 -N -r -h 127.0.0.1 -u musing -p musing < deploy/export-tracks.sql > tracks-seed.sql
scp tracks-seed.sql ubuntu@<서버>:~/

# 2) 서버에서
cd ~/musing
docker compose -f docker-compose.prod.yml exec -T db sh -c \
  'MYSQL_PWD="$MYSQL_PASSWORD" mysql --default-character-set=utf8mb4 -u"$MYSQL_USER" "$MYSQL_DATABASE"' < ~/tracks-seed.sql
```
넣은 뒤 곡 수가 파일의 INSERT 수(`grep -c ^INSERT tracks-seed.sql`)와 같은지 확인한다.
```bash
echo "SELECT COUNT(*) FROM tracks WHERE origin IN ('CHART', 'SURVEY');" | docker compose -f docker-compose.prod.yml exec -T db sh -c \
  'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u"$MYSQL_USER" "$MYSQL_DATABASE"'
```
이미 있는 곡은 빈 값만 채우므로 여러 번 실행해도 된다. `tracks-seed.sql`은 커밋하지 않는다.

감정값이 아직 없는 곡도 함께 옮겨진다. 서버 `.env`에 `FREQBLOG_API_KEY`와 `FREQBLOG_AUTO_ENABLED=true`가 있으면
매일 새벽 3시 30분에 최대 200곡씩 채운다. 잘 돌았는지는 앱 로그에서 `감정값 배치 완료`를 찾는다.

### 수동 롤백
```bash
cd ~/musing
APP_IMAGE=ghcr.io/twowordoneword/oneword_be:<되돌릴 커밋 SHA> docker compose -f docker-compose.prod.yml up -d
```

### 관리자 배치 실행
관리자 API는 nginx에서 막혀 있다. 서버에 SSH로 들어가 직접 호출한다.
```bash
curl -X POST http://127.0.0.1:8080/api/v1/admin/batch/chart -H "X-Admin-Token: $(grep ^ADMIN_TOKEN= ~/musing/.env | cut -d= -f2-)"
```

---

## 백업과 되돌리기

매일 새벽 4시 30분에 백업하고 최근 7개를 남긴다. 서버에서 `crontab -e`로 아래 한 줄을 넣는다.
```
30 4 * * * $HOME/musing/backup-db.sh >> $HOME/musing/backup.log 2>&1
```
그 시각에 서버가 꺼져 있으면 백업하지 않는다. 필요할 때만 켜 쓴다면 끄기 전에 `~/musing/backup-db.sh`를 직접 실행한다.

백업 파일은 같은 서버에 있어 **서버를 지우면 함께 사라진다.** 가끔 내 컴퓨터로 옮겨 둔다.
```bash
scp -i <키 파일>.pem 'ubuntu@<탄력적 IP>:~/musing/backups/*.sql.gz' <보관할 폴더>/
```

되돌리기는 지금 내용을 덮어쓴다. 먼저 지금 상태를 한 번 더 백업한다.
```bash
cd ~/musing && ./backup-db.sh
docker compose -f docker-compose.prod.yml stop app
gzip -dc backups/<파일 이름>.sql.gz | docker compose -f docker-compose.prod.yml exec -T db sh -c \
  'MYSQL_PWD="$MYSQL_PASSWORD" mysql --default-character-set=utf8mb4 -u"$MYSQL_USER" "$MYSQL_DATABASE"'
APP_IMAGE=$(cat .deployed-image) docker compose -f docker-compose.prod.yml up -d
docker compose -f docker-compose.prod.yml restart nginx
```

---

## 요금 줄이기와 정리

- **안 쓸 때 끄기** — EC2 콘솔에서 인스턴스를 **중지**하면 서버 요금이 멈춘다. 디스크와 탄력적 IP 요금은 계속 나온다.
  다시 시작하면 컨테이너는 알아서 뜬다.
- **완전히 그만둘 때** — 백업을 내 컴퓨터로 옮긴 뒤 인스턴스 **종료**, 탄력적 IP **릴리스**, 남은 볼륨과 스냅샷 삭제까지 한다.
  `docker compose down -v`와 인스턴스 종료는 DB를 지우며 되돌릴 수 없다.

## 나중에: DB를 RDS로 분리
1. RDS(MySQL 8.0)를 퍼블릭 액세스 **끔**으로 만들고, 3306은 **EC2 보안 그룹에서만** 허용한다.
2. 앱을 멈추고 백업 파일을 RDS에 넣는다.
3. 서버 `.env`에 `DB_URL`과 `DB_USERNAME`을 채우고 `DB_PASSWORD`를 RDS 비밀번호로 바꾼 뒤 app을 다시 띄운다.
4. 확인이 끝나면 compose의 `db`와 app의 `depends_on`을 지운다.

---

## 운영 DB 스키마 드리프트 점검

Flyway baseline으로 넘어온 DB는 V1이 실행된 적이 없어 제약이 빠져 있을 수 있다(로컬에서 `uq_users_provider`가 없던 사례).
첫 배포 뒤에 한 번 돌린다.

```bash
cd ~/musing
docker compose -f docker-compose.prod.yml exec -T db sh -c \
  'MYSQL_PWD="$MYSQL_PASSWORD" mysql --default-character-set=utf8mb4 -u"$MYSQL_USER" "$MYSQL_DATABASE"' < schema-check.sql
```

- 첫 번째 결과: 인덱스·외래키 목록. `status`가 전부 `OK`면 통과. 문제 행이 맨 위에 나온다.
  - `MISSING` — 없음 / `MISMATCH` — 컬럼 순서·유니크·참조가 다름 / `UNEXPECTED` — `users.email` 단일 유니크가 남아 있거나(V3 미적용), 지운 일기 컬럼이 남아 있음(V4 미적용)
- 두 번째 결과: `flyway_schema_history`. V1~V8이 `success = 1`이어야 한다.

**새로 만든 DB**라면 앱이 처음 뜰 때 Flyway가 V1부터 실행하므로 드리프트가 생기지 않는다. 기존 DB를 옮겨 오는 경우에만 특히 주의한다.

---

## 보안 체크리스트
- [ ] 보안 그룹에 22·80·443만 열림 (8080, 3306 닫힘)
- [ ] 루트 계정 MFA 켜짐, 예산 알림 설정
- [ ] SSH는 키로만 로그인 (`sudo sshd -T | grep passwordauthentication` → `no`)
- [ ] 백업이 매일 만들어지고 서버 밖에도 있음
- [ ] `.env` 권한 600, 저장소에 커밋되지 않음
- [ ] `CORS_ALLOWED_ORIGIN_PATTERNS`에 실제 프론트 출처만
- [ ] HTTPS 인증서 갱신 동작 확인 (`sudo certbot renew --dry-run`)
