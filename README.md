<p align="center">
  <img src="https://raw.githubusercontent.com/ON-Dongne/artifact/master/assets/logo-horizontal.png" alt="ON동네 로고" width="300" />
</p>

<h1 align="center">ON동네 — 백엔드 서버 (backend)</h1>

<p align="center">
  <b>공공 실종경보 수집, LLM 인상착의 추출, Geohash-8 비식별 발길 밀집도, 실시간 WebSocket 및 다중 도메인 파기 서버</b><br />
  운영 서비스: <a href="https://ondongne.site"><b>https://ondongne.site</b></a> |
  명세 저장소: <a href="https://github.com/ON-Dongne/artifact"><b>ON-Dongne/artifact</b></a> |
  프론트엔드: <a href="https://github.com/ON-Dongne/frontend"><b>ON-Dongne/frontend</b></a>
</p>

<p align="center">
  <a href="https://github.com/ON-Dongne/backend/actions/workflows/ci.yml"><img src="https://github.com/ON-Dongne/backend/actions/workflows/ci.yml/badge.svg" alt="Backend CI" /></a>
  <a href="https://github.com/ON-Dongne/backend/actions/workflows/cd.yml"><img src="https://github.com/ON-Dongne/backend/actions/workflows/cd.yml/badge.svg" alt="Production CD" /></a>
</p>

---

## 주요 기능 및 아키텍처

1. **실종경보 발령, 조회 및 LLM 인상착의 추출 (`alert`)**
   - 시민 위치 기준 반경(`1km`, `2km`, `3km`, `5km`) 및 전체 진행 중 경보 조회
   - 경보 원문에서 상의, 하의, 신발, 모자, 체형 등 구조화 착의 정보를 비동기 추출(실패 시에도 원문 조회 보장)
   - 반복 시연용 `TEST` 모의 경보 발령 및 시드 경보 재생성(실제 공공 경보와 분리 표시)
2. **공공 API 이중 수집 및 좌표 변환 (`alert.sync`)**
   - 행정안전부 긴급재난문자(`2분` 주기)와 경찰청 안전Dream 실종경보(`10분` 주기) 자동 수집 및 비식별 호출 이력 기록
   - Kakao Local 지오코딩 기반 정밀도 분류(`EXACT`, `REGION`, `NONE`), 관리자 출처 검증 및 동일 사건 수동 연결
3. **카카오 OAuth 인증 및 수색 세션 관리 (`auth`, `search`)**
   - Stateless JWT 인증 및 카카오 로그인, 개발/시연 환경 전용 시험 로그인(`ONDONGNE_AUTH_DEMO_ENABLED`)
   - 수색 동의 중에만 연속 위치를 묶음(`POST /api/searches/{sessionId}/tracks`) 수집하며 거리, 속도, 정확도 기반 유효 이동 판정
4. **역추적 방지 발길 밀집도 및 실시간 채널 (`search`, `report`)**
   - **셀 이탈 후 5분 지연 성숙 + 진행 중 세션 최근 3개 고유 셀 제외** 보호 장치를 거친 Geohash-8 구간별 고유 참여자 수 4단계 집계
   - 공개 경보 채널(`/ws/alerts/{alertId}`) 및 관리자 인증 채널(`/ws/admin`) 실시간 WebSocket 브로드캐스트
   - 1회성 위치 확인 기반 시민 목격 제보(JSON 및 사진 첨부 Multipart)와 관제 상태 처리
5. **공식 해제 및 다중 도메인 원자료 파기 (`alert.release`)**
   - 해제 확정 즉시 시민 조회(`404 ALERT_NOT_FOUND`), 진행 중 쓰기(`409 ALERT_RELEASED`), 실시간 채널(`ALERT_RELEASED`) 차단
   - `ALERT`, `SEARCH`, `DENSITY`, `REPORT` 4개 도메인 파기 서비스를 각각 독립 트랜잭션(`REQUIRES_NEW`)으로 호출하고 실패 시 지수 백오프 재시도 및 `30초` 확인 파기 수행
   - 실명, 원문, 주소, 원좌표, 제보 메모, 사진 파일명을 일절 남기지 않는 비식별 해제 감사 이력(`GET /api/admin/releases`)

---

## 기술 스택

| 구분 | 기술 |
| :--- | :--- |
| 언어 및 런타임 | Java 17 바이트코드 타깃 (JDK 17 이상 빌드 지원, 배포 이미지 `eclipse-temurin:17-jre`) |
| 프레임워크 | Spring Boot 4.2.1 (WebMVC, Security OAuth2 Jose, Data JPA, Validation, WebSocket) |
| 데이터베이스 및 마이그레이션 | PostgreSQL 16, Flyway (`V202612201500` ~ `V202612231000` 도메인별 버전 관리), Hibernate `ddl-auto: validate` |
| 테스트 | JUnit 5, MockMvc, Testcontainers (`postgres:16` 실 컨테이너 통합 테스트 45개 스위트 / 193건) |
| 운영 및 배포 | Docker Compose (`compose.prod.yaml`), Nginx 1.27 (TLS / 정적 PWA / WebSocket 프록시), GitHub Actions CI/CD |

---

## 로컬 실행 방법

### 1. 개발용 PostgreSQL 실행 및 환경 변수 준비

```bash
cp .env.example .env
docker compose up -d db
```

`.env` 파일에 데이터베이스 계정(`DB_USERNAME`, `DB_PASSWORD`)과 외부 연동 키(`KAKAO_CLIENT_ID`, `KAKAO_REST_API_KEY`, `OPENAI_API_KEY`, `SAFETYDATA_SERVICE_KEY`, `SAFE182_ESNTL_ID`, `SAFE182_AUTH_KEY`)를 필요에 따라 설정합니다. 공공 API 키가 비어 있으면 해당 수집기는 `SKIPPED_NO_KEY`로 안전하게 건너뜁니다.

### 2. 서버 실행 및 테스트

```bash
# 로컬 서버 실행 (기본 포트 8080, local 프로필에서 /swagger-ui.html 활성화)
./gradlew bootRun

# 전체 통합 테스트(Testcontainers PostgreSQL 16) 및 실행 JAR 빌드
./gradlew test bootJar
```

---

## 운영 배포 (`deploy/`)

단일 서버(AWS EC2)에서 Nginx + Spring Boot + PostgreSQL 16 컨테이너 구성을 [`deploy/deploy.sh`](./deploy/deploy.sh) 한 번으로 빌드 및 무중단 교체합니다.

```bash
# backend 저장소 루트에서 실행 (옆 폴더 ../frontend 정적 빌드 포함)
bash deploy/deploy.sh
```

- [`compose.prod.yaml`](./compose.prod.yaml): `db`(`postgres:16`), `backend`, `nginx`(`nginx:1.27-alpine`) 컨테이너 오케스트레이션 (DB와 백엔드 포트는 외부 비노출)
- [`deploy/nginx.conf`](./deploy/nginx.conf): HTTPS(Let's Encrypt), PWA 정적 자산 서빙, `/api` 및 `/ws` WebSocket 업그레이드 리버스 프록시
- [`.github/workflows/ci.yml`](./.github/workflows/ci.yml) / [`cd.yml`](./.github/workflows/cd.yml): 모든 PR 및 `master` 푸시 시 Testcontainers 193건 자동 검증 + Docker 이미지 빌드 검사 및 EC2 SSH 배포 워크플로우

---

## 패키지 구조

```text
src/main/java/com/ondongne/
├── admin/          # 관제 대시보드 집계 및 공공 수집 수동 실행/상태 API
├── alert/          # 경보 발령/조회, LLM 착의 추출, 공공 수집(sync), 공식 해제 및 파기(release)
├── auth/           # 카카오 OAuth, JWT 발급/필터, 시험 로그인, 사용자 반경 설정
├── common/         # 공통 예외(ErrorCode, ErrorResponse), 설정, 요청 로깅, WebSocket 설정
├── report/         # 시민 목격 제보, 첨부 이미지 검증/저장, 관제 피드 및 도메인 파기 서비스
└── search/         # 수색 세션, 위치 묶음 판정기, Geohash-8 지연 밀집도 집계, 합성 경로 벤치마크, 파기 서비스
```
