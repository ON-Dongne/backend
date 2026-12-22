#!/usr/bin/env bash
# ON동네 1차 배포 (research 4절). 배포 서버의 backend 저장소 루트에서 실행한다: bash deploy/deploy.sh
#
# 준비
#   - backend 저장소 옆에 frontend 저장소가 있다(다른 곳이면 FRONTEND_DIR=/경로 로 지정).
#   - backend/.env: .env.example을 복사해 채운다. ONDONGNE_DOMAIN, DB_USERNAME, DB_PASSWORD, OPENAI_API_KEY 필수.
#   - frontend/.env.production.local: VITE_USE_MOCK=false, VITE_KAKAO_JS_KEY=(배포 도메인을 허용한 키).
#   - Docker, Docker Compose, Node.js(npm), JDK 17 이상.
#
# 인증서 최초 발급 (nginx를 처음 띄우기 전에 한 번. 443 설정이 인증서 파일을 찾으므로 먼저 받아야 한다)
#   도메인 A 레코드가 이 서버 IP를 가리키고 80 포트가 열려 있어야 한다.
#   docker run --rm -p 80:80 -v /etc/letsencrypt:/etc/letsencrypt certbot/certbot \
#     certonly --standalone -d "$ONDONGNE_DOMAIN" -m <운영 메일> --agree-tos --no-eff-email -n
#
# 인증서 갱신 (nginx가 떠 있는 상태, cron 등으로 하루 한 번)
#   docker run --rm -v /etc/letsencrypt:/etc/letsencrypt -v "$PWD/deploy/certbot:/var/www/certbot" certbot/certbot \
#     renew --webroot -w /var/www/certbot -n \
#   && docker compose -f compose.prod.yaml exec nginx nginx -s reload
set -euo pipefail

# 동시 배포 실행(CI 또는 수동 SSH)이 ./deploy/www 교체나 docker compose에서 경합하지 않도록 직렬화한다
if command -v flock >/dev/null 2>&1; then
  exec 9>/tmp/ondongne-deploy.lock
  echo "[lock] 배포 잠금 대기 중 (/tmp/ondongne-deploy.lock)"
  flock -w 600 9
fi

cd "$(dirname "$0")/.."
FRONTEND_DIR="${FRONTEND_DIR:-../frontend}"

if [[ ! -f .env ]]; then
  echo ".env가 없습니다. .env.example을 복사해 채운 뒤 다시 실행하세요." >&2
  exit 1
fi
if [[ ! -d "$FRONTEND_DIR" ]]; then
  echo "frontend 저장소를 찾지 못했습니다: $FRONTEND_DIR" >&2
  exit 1
fi

# 이 값이 없으면 화면이 서버 대신 목 데이터를 보여 준다(frontend src/api/client.js)
if [[ "${VITE_USE_MOCK:-}" != "false" ]] && ! grep -qsE '^VITE_USE_MOCK=false[[:space:]]*$' "$FRONTEND_DIR/.env.production.local"; then
  echo "$FRONTEND_DIR/.env.production.local에 VITE_USE_MOCK=false를 넣은 뒤 다시 실행하세요." >&2
  exit 1
fi

# 빌드가 모두 성공한 뒤에만 떠 있는 서비스를 바꾼다
echo "[1/3] 화면 빌드"
(cd "$FRONTEND_DIR" && npm ci && npm run build)

echo "[2/3] 서버 jar 빌드"
# 실행 권한이 없는 체크아웃에서도 돌도록 bash로 부른다
bash ./gradlew bootJar

echo "[3/3] 화면 교체와 컨테이너 실행"
# 이전 화면 파일을 비운다. 폴더 자체를 지우면 떠 있는 nginx에는 지워진 옛 폴더가 묶여 403이 난다
mkdir -p ./deploy/www ./deploy/certbot
find ./deploy/www -mindepth 1 -delete
cp -r "$FRONTEND_DIR/dist/." ./deploy/www/
docker compose -f compose.prod.yaml up -d --build
# 바뀐 nginx 설정, 화면 폴더, 새 backend 주소를 다시 읽게 한다
docker compose -f compose.prod.yaml up -d --no-deps --force-recreate nginx
docker compose -f compose.prod.yaml ps
