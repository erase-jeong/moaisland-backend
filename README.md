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

브라우저의 HttpOnly 쿠키로 가족을 구분합니다. 쿠키를 삭제하거나 만료시키면 가족을 복구할 수 없습니다. 로그아웃은 같은 브라우저에서 PIN으로 다시 열 수 있는 잠금입니다. 기기 간 계정 연결 및 기존 로컬 기록 가져오기는 지원하지 않습니다. 독립 Expo 빌드와 네이티브 앱은 기존 기기 저장을 사용합니다.

- python3 verify.py 는 응답 상태와 번들을 확인합니다.
- python3 test_family.py 는 로컬 8181에서만 테스트 가족과 거래를 생성합니다.
- python3 verify.py https://moaisland.creampluslabs.com/ 는 운영 데이터를 작성하지 않습니다.


## 서버 설치와 복구

Ubuntu 서버 ~/moa 경로에 compose.yaml과 compose.prod.yaml을 복사하고 서버별 .env에 고유한 DB_PASSWORD를 지정합니다. 기존 통합 JAR에서 `python3 ops/export-web.py build/libs/moaisland.jar`로 웹 파일을 준비합니다. Nginx가 HTTPS를 받아 127.0.0.1:8181로 전달합니다. PostgreSQL은 내부 Docker 네트워크에서만 연결합니다.

관리자가 ops/receive.sh를 서버 ~/moa/receive.sh에 설치하고 전용 공개키의 authorized_keys 항목에는 restrict와 이 스크립트의 강제 명령을 설정합니다. 관리자만 서버 스크립트 및 Compose 구성을 갱신합니다. 앱 배포 전에 DB 덤프를 서버 내부 backups 폴더에 보관합니다. 7일 넘은 배포용 덤프는 다음 정상 배포 시 정리됩니다. 별도 외부 백업은 포함하지 않습니다.

애플리케이션 교체 중 잠시 요청이 실패할 수 있습니다. 상태 검사 실패 시 직전 JAR로 복구하며 DB 스키마를 자동으로 되돌리지는 않습니다. 변경할 때 이전 버전과 호환되는 마이그레이션을 사용하세요. 수동 복구는 해당 브랜치에서 문제 커밋을 revert한 다음 배포 이력을 확인합니다.
