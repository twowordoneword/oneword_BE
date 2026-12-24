#!/usr/bin/env bash
# DB를 압축 파일로 백업하고 오래된 것은 지운다. 서버의 ~/musing 에서 cron이 매일 실행한다.
#
#   ./backup-db.sh                 # 백업
#   BACKUP_KEEP=14 ./backup-db.sh  # 남길 개수 바꾸기 (기본 7)
#
# 되돌리는 방법은 docs/DEPLOY.md "백업과 되돌리기" 참고.
set -euo pipefail
cd "$(dirname "$0")"
umask 077   # 사용자 정보가 들어 있으므로 본인만 읽는다

KEEP="${BACKUP_KEEP:-7}"
[[ "$KEEP" =~ ^[1-9][0-9]*$ ]] || { echo "BACKUP_KEEP은 1 이상의 숫자여야 합니다: $KEEP" >&2; exit 1; }

mkdir -p backups
out="backups/musing-$(date +%Y%m%d-%H%M%S).sql.gz"
tmp="$out.part"
trap 'rm -f "$tmp"' EXIT

# 비밀번호는 컨테이너의 환경변수를 쓴다. 서버의 명령 기록이나 프로세스 목록에 남지 않는다.
docker compose -f docker-compose.prod.yml exec -T db sh -c \
  'MYSQL_PWD="$MYSQL_PASSWORD" exec mysqldump --default-character-set=utf8mb4 --single-transaction --no-tablespaces -u"$MYSQL_USER" "$MYSQL_DATABASE"' \
  | gzip > "$tmp"

# 중간에 끊긴 파일을 백업으로 남기지 않는다. 정상 종료한 덤프에는 마지막 줄에 이 표시가 있다.
gzip -dc "$tmp" | tail -n 1 | grep -q 'Dump completed' || { echo "백업이 끝까지 만들어지지 않았습니다" >&2; exit 1; }
mv "$tmp" "$out"

# 새 백업이 성공한 뒤에만 오래된 것을 지운다.
ls -1 backups/musing-*.sql.gz | sort -r | tail -n +"$((KEEP + 1))" | while IFS= read -r old; do rm -f -- "$old"; done
echo "백업 완료: $out ($(du -h "$out" | cut -f1))"
