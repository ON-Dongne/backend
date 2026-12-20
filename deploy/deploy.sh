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

echo "[1/3] 화면 빌드"
(cd "$FRONTEND_DIR" && npm ci && npm run build)
# 이전 배포의 화면 파일을 비우고 새 빌드로 바꾼다
rm -rf ./deploy/www
mkdir -p ./deploy/www ./deploy/certbot
cp -r "$FRONTEND_DIR/dist/." ./deploy/www/

echo "[2/3] 서버 jar 빌드"
./gradlew bootJar

echo "[3/3] 컨테이너 실행"
docker compose -f compose.prod.yaml up -d --build
docker compose -f compose.prod.yaml ps
