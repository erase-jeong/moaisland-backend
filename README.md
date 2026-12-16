# 모아섬 백엔드

Spring Boot · Java 21 · PostgreSQL 17

[개발 웹](https://dev-moaisland.creampluslabs.com/) · [운영 웹](https://moaisland.creampluslabs.com/) · [배포 이력](https://github.com/erase-jeong/moaisland-backend/actions/workflows/backend.yml)

개발과 운영은 서로 다른 Lightsail 인스턴스, DB 볼륨, SSH 키를 사용합니다. 개발 주소는 인터넷에서 접근 가능하므로 테스트 데이터만 사용하세요. 웹 파일은 백엔드 자동 배포에 포함되지 않습니다.

## 브랜치와 배포

- `dev`에 push하면 개발 환경을 대상으로 합니다. 개발 완료 후 `dev`에서 `prod`로 PR을 열고 병합하면 운영 배포가 시작됩니다.
- `prod`에 직접 push해도 운영 배포가 시작되므로 병합 전에 변경 사항을 확인하세요.
- PR에서는 별도 PostgreSQL로 테스트만 실행합니다. 브랜치별로 최신 커밋만 배포하며 Actions의 Backend 메뉴에서 해당 브랜치로 수동 재실행할 수 있습니다.
- 저장소 변수 `DEV_READY`, `PROD_READY`가 각각 `true`일 때만 해당 배포를 실행합니다. 환경별로 같은 이름의 브랜치만 허용합니다.
- 두 GitHub 환경에 개별 배포키 `SSH_PRIVATE_KEY`와 변수 `SSH_HOST`, `SSH_KNOWN_HOSTS`, `BASE_URL`을 등록합니다. 운영 DB 자격 증명과 관리자 키는 GitHub에 올리지 않습니다.

## 백엔드 단독 빌드

```sh
./gradlew -PapiOnly bootJar
```

로컬 PostgreSQL에 DB_URL과 DB_PASSWORD를 지정해 실행합니다. API 단독 빌드에는 웹 파일이 포함되지 않습니다. 운영 웹 파일은 서버의 web 폴더에 별도로 유지합니다.

## 로컬 통합 실행 (인접한 react-native 프로젝트 필요)

Java 21, Docker Compose, Node.js, Python 3를 사용합니다. backend와 react-native가 나란히 있는 상위 폴더에서 실행합니다.

```sh
(cd react-native && npm ci && npm run build:web)
cd backend
test -f .env || (umask 077; printf 'DB_PASSWORD=%s\n' "$(openssl rand -hex 32)" > .env)
./gradlew bootJar
docker compose up -d
python3 verify.py
```

앱 시작 후 http://127.0.0.1:8181/ 에 접속합니다. 서버 기동 중에는 검사가 실패할 수 있습니다. 로그는 `docker compose logs app`으로 확인합니다. 다시 빌드하면 `docker compose up -d --force-recreate app`으로 교체합니다. 종료는 `docker compose down`을 사용합니다. 기존 데이터 볼륨을 유지할 때는 .env를 보존합니다.

## 데이터 저장과 검증

Spring Boot로 제공하는 웹 앱은 같은 도메인의 /api/family를 이용합니다. 상태는 PostgreSQL family_accounts에, 거래는 ledger에 같은 트랜잭션으로 저장합니다. 서버가 부모 권한을 확인하고 행 잠금 및 revision으로 중복 쓰기를 막습니다. 서버용 빌드의 static/index.html에 moa-api 표시가 필요합니다.

브라우저의 HttpOnly 쿠키로 가족을 구분합니다. 쿠키를 삭제하거나 만료시키면 가족을 복구할 수 없습니다. 로그아웃은 같은 브라우저에서 PIN으로 다시 열 수 있는 잠금입니다. 관리 기기의 부모 모드에서 아이 기기 한 대를 연결할 수 있습니다. 기존 로컬 기록을 서버로 가져오는 기능은 제공하지 않습니다.

## 모아톡

관리 기기에서 부모 PIN을 확인하고 가족 설정에서 연결 코드를 발급합니다. 아이 기기는 첫 화면에서 ‘가족 코드로 참여’를 누릅니다. 코드와 PIN을 로그나 메시지에 남기지 마세요.

- POST /api/family/invite, /join, /disconnect로 일회용 코드 발급과 사용, 연결 해제를 처리합니다. 만료 시간은 10분입니다. 재연결하면 이전 아이 기기의 요청은 거절됩니다.
- GET /api/family/sync는 현재 revision과 기기 권한만 반환합니다. 화면이 활성화되어 있을 때 2.5초마다 확인하고 변경된 경우에만 전체 상태를 가져옵니다.
- POST /api/family/actions는 message, sticker, seen, share, mission, accept, complete, reward, retry와 기존 용돈 요청 및 승인 동작을 처리합니다. 부모 토큰은 관리 기기에서만 유효합니다.
- 최근 메시지 100개와 미션, 읽음 위치는 가족별 JSONB에 저장합니다. 읽음만 변경된 경우와 실제 상태 변경을 구별해 이전 상태에서 보낸 중복 지급을 거부합니다. 발신자를 서버가 결정합니다.
- 대화는 가족 구성원이 함께 보는 공간입니다. 개인정보, 사진, 외부 공유를 위한 기능은 제공하지 않습니다. 계정 복구와 시스템 푸시 알림은 지원하지 않습니다.

- python3 verify.py 는 응답 상태와 번들을 확인합니다.
- python3 test_family.py 는 로컬 8181에서만 테스트 가족과 거래를 생성합니다.
- python3 verify.py https://moaisland.creampluslabs.com/ 는 운영 데이터를 작성하지 않습니다.


## 서버 설치와 복구

Ubuntu 서버 ~/moa 경로에 compose.yaml과 compose.prod.yaml을 복사하고 서버별 .env에 고유한 DB_PASSWORD를 지정합니다. 기존 통합 JAR에서 `python3 ops/export-web.py build/libs/moaisland.jar`로 웹 파일을 준비합니다. Nginx가 HTTPS를 받아 127.0.0.1:8181로 전달합니다. PostgreSQL은 내부 Docker 네트워크에서만 연결합니다.

관리자가 ops/receive.sh를 서버 ~/moa/receive.sh에 설치하고 전용 공개키의 authorized_keys 항목에는 restrict와 이 스크립트의 강제 명령을 설정합니다. 관리자만 서버 스크립트 및 Compose 구성을 갱신합니다. 앱 배포 전에 DB 덤프를 서버 내부 backups 폴더에 보관합니다. 7일 넘은 배포용 덤프는 다음 정상 배포 시 정리됩니다. 별도 외부 백업은 포함하지 않습니다.

애플리케이션 교체 중 잠시 요청이 실패할 수 있습니다. 상태 검사 실패 시 직전 JAR로 복구하며 DB 스키마를 자동으로 되돌리지는 않습니다. 변경할 때 이전 버전과 호환되는 마이그레이션을 사용하세요. 수동 복구는 해당 브랜치에서 문제 커밋을 revert한 다음 배포 이력을 확인합니다.

## 모아톡 친구 대화

로컬에서 API를 실행한 뒤 `python3 test_family.py && python3 test_friends.py`로 테스트한다. 실제 사용자 DB에서 실행하지 않는다.
`/api/family/friends`는 기존 기기 쿠키와 X-Moa 헤더를 사용한다. code 발급 → connect → 발급자 accept → 두 가족의 부모가 각각 approve → messages 순서다. 부모 승인은 기존 PIN 세션을 사용한다. 친구는 가족당 한 명의 자녀 프로필로 식별하며 용돈과 가족 정보는 공유하지 않는다. 방별 최근 100개를 저장한다. report는 선택한 수신 문장만 신고자 가족에 남기고 block과 같이 대화를 지우며 재연결을 막는다. reviewed로 신고 문구를 지운다. DB 백업은 별도 보관 주기를 따른다.

### 실시간 알림

로컬에서 API 스키마 초기화 후 `WEB_ORIGIN=http://127.0.0.1:8181 bash socket/start.sh`를 실행한다. 서버에서는 외부 HTTPS origin을 지정하고 Nginx의 TLS server에 socket/nginx.conf를 포함한다. 별도 관리 작업이며 API 배포 키로 수행하지 않는다. 환경별 .env.socket 파일은 비공개로 유지한다.
PostgreSQL 커밋 후 LISTEN/NOTIFY → socket 컨테이너 → 브라우저로 family 또는 friends 신호만 전송한다. 소켓 계정은 사용 가능한 기기 해시 뷰만 조회한다. API에서 권한을 재검사해 내용을 조회한다. 연결 복구 시 다시 조회하고 주기적 HTTP 동기화로 유실에 대비한다. 모바일은 HTTP 동기화를 사용한다.
