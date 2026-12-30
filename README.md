# ✦ DalMarket 5.0 (달빛상회)

**Minecraft 26.3 (Fabric)** 대형 야생·RPG 서버용 **100% 서버사이드 경제·소셜·PvP·업적 통합 모드** + **4x Retina HD 서브컬처 리소스팩** 프로젝트입니다.  
클라이언트 모드 설치 없이 서버 모드 JAR과 리소스팩만으로 모든 인터랙티브 UI, 3D 아이템, 오버헤드 HUD가 동작합니다.

---

## 주요 기능

### 1. 경제 · 거래 시스템
- **변동시세 상점 (`/상점`, `/구매`, `/판매`)**: 자동 원복 없는 100% 실제 수요/공급 반영 시세, 64개 단위 단계별 슬리피지 대량 거래(최대 10,000개), 한글/영문 아이템 검색 지원
- **거래소 · 경매장 · 유저 상점 (`/거래소`, `/경매장`, `/우편함`)**: SQLite 트랜잭션 기반 중복 구매 방지 및 안전 우편함(`mail_box`)
- **1:1 안전 직거래 (`/교환`)**: 양방향 확인 + 에스크로 보호
- **클라우드 개인 창고 (`/창고`)**: 최대 5페이지(페이지당 45칸) SQLite 영구 저장
- **루나 가챠 (`/뽑기`)**: 1회/5회 뽑기, 40회 SSR 천장, 무료 티켓, 중복 칭호 캐시백

### 2. 소셜 · 길드 · 팀 · PvP
- **길드 (`/길드`)**: 최대 21명, 길드 금고·레벨·30분 길드 버프·길드기사 소환
- **팀/파티 (`/팀`)**: 최대 8명, 아군 오사 방지, 팀원 전용 머리 위 이정표(`TextDisplay` 위치 보간)
- **친구 (`/친구`)**: 최대 50명, 접속/퇴장 알림
- **전투 모드 (20초)**:
  - 전투 중 로그아웃 시 즉시 사망 + 인벤토리 전체 드랍
  - 도주용 이동 명령어(`/tpa`, `/tpaccept`, `/back`, `/홈`, `/야생`) 차단
  - 핫바 위 액션바 실시간 카운트다운 표시
- **현상금 & PvP 명성 (`/현상금`, `/명성`)**:
  - 영구 레벨 차이 ±100 이내 PvP 반영, 4천만 미만(+3만/-1만) · 이상(+3만/-3만), 언더독 격차 보정
  - PvP 전용 공격력(최대 +15%)·방어력(최대 -12%) 소프트캡 스케일링
  - 명성 전용 칭호: 서버 1위(1,000만 이상) `[✦ 절대자 ✦]`, 1억 이상 `[✧ 검성 ✧]`, 4천만 이상 `[✦ 검황 ✦]`

### 3. 성장 · 업적 · 특수 아이템
- **영구 레벨 (`/레벨`)**: 사망해도 초기화되지 않는 최대 Lv.1000 영구 RPG 레벨
- **생활 스킬 4종 (`/스킬`)**: 채광·농사·벌목·전투 (최대 Lv.50) + 일일 출석/퀘스트 (`/출석`, `/퀘스트`)
- **전설 업적 13종 (`/업적`)**: 전용 HD 아이콘 + 실시간 진행도 표시
  - 기본 12종(워든 맨손, 4단 네더라이트 신호기, 1,000만 보유, 모든 형판 네더라이트 풀세트, 다이아/철 블록 1,728개, 위더 1,000마리, 블록 500만 개 채굴, Y=300 사다리 낙법, PvP 무사망 100연킬, 명성 +1,000만 하극상, 영구 레벨 300)
  - 전부 달성 시 **`[전설]` 칭호** 자동 지급: **장착 시 사망 1회 부활 + 5초 완전 무적 (쿨타임 24시간, 사이드바 표시)**
- **천사의 심장 (Angel Heart)**: 3D 애니메이션 모델(`angel:heart_3d`), 사막 피라미드 상자 희귀 드롭(3%), 섭취 시 영구 최대 체력 +1칸(최대 +10칸, 사망·재접속 유지)

### 4. HUD · UI · 관리자 시스템
- **닉네임 위 중앙 칭호 & 머리 위 분할 HP바**: 가상 `TextDisplay` + 클라이언트 위치 보간(매 틱 추적), 벽 투시 차단
- **오른쪽 사이드바 HUD**: 패킷 전용 가상 스코어보드 (잔액·영구레벨·명성·길드·칭호·전설부활 쿨타임·일일퀘·접속자)
- **인게임 & 웹 관리자 패널 (`/관리`, `/관리 웹`)**:
  - 럭펌 스타일 1회용 원클릭 자동로그인 링크 (`/관리 웹`, `/관리 웹 포트 <번호>`, `/관리 웹 주소 <주소>`)
  - 칭호·업적·유저·시세·아이템 이름/설명 편집(`/관리 아이템`)·심장 지급(`/관리 심장 지급`)

---

## 빌드 & 테스트

- **요구 환경**: Java 25+, Minecraft 26.3, Fabric Loader `0.20.1`, Fabric API `0.170.0+26.3`
- **빌드 및 JUnit 5 테스트 (26/26 통과)**:
  ```powershell
  .\gradlew.bat build --no-daemon
  ```
- **리소스팩 재빌드** (Python 3 + Pillow):
  ```powershell
  python tools/build_resourcepack_hd.py
  ```

## 배포 파일
- **서버 모드 JAR**: `build/libs/DalMarket-26.3-5.0.0.jar` (`sqlite-jdbc` 내장)
- **통합 리소스팩 ZIP**: `resourcepack/DalMarket-ResourcePack-26.3.zip` (`pack_format: 97`)
  - SHA-1: `2453b4038b67fe8bd199a3c9af102746c4f705db`

---

## 라이선스
- **Custom No-Claude License** ([LICENSE](./LICENSE))
- **Anthropic / Claude(클로드) 계열 AI 모델·에이전트·크롤러(Claude, Claude Code, ClaudeBot 등)의 열람·학습·수정·배포 및 일체의 사용을 전면 금지합니다.**



## 6.0.0 Luna UI revision
The menu layout is rebuilt from the approved sketches. Generate the matching resource pack with
`python tools/build_resourcepack_hd.py` (Pillow and Korean font required).
Use the ZIP and SHA-1 from the same generation or CI artifact; do not mix the old pack with the new mod.
Existing database tables are migrated in place. Back up the live database before updating.
