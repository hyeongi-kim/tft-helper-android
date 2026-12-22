# 📱 TFT 메타 도우미 v3.3 — Android Kotlin 앱

롤토체스(TFT) 모바일 화면을 Android 공식 화면 캡처(`MediaProjection`)로 읽어,
**메타 덱 Top 3 · 캐리별 템/초밥 조각 · 하위 캐리 이행 · 해금 징검다리 · 특수 아이템/모루 선택 · 증강 집기/리롤 루트 · 운영 한 줄 힌트 · 빈집 우회/카운터 팁**을 떠 있는 오버레이 카드로 보여주는
개인용 도우미입니다.

- **v3.3 (versionCode 6 / versionName "3.3")** — 실기기 v3.2 스크린샷 5장(65276/65278/65280/65282/65284)으로 **0인식·오탐·증강 번호 혼선·설명 부족** 수정
  - 🔎 **실기기 진단줄**: 펼친 오버레이에 `🔎 프레임 2048×945 · stage 1-3 · lv ✗ · gold ✗ · syn 0 · board 0 · item 0+3조각 · info gate✓ OCR✗ · aug gate✓ 2/3칸 헤더✓ · ⚠ …` 한 줄 — 해상도·게이트·OCR·잡힌 예외를 그대로 노출
  - 🧠 **증강 3칸을 화면 위치 그대로 표시(#1 왼쪽 · #2 가운데 · #3 오른쪽)**: DB에 없는 카드(`안전 요원 근무 중`)도 **빼지 않고** `(DB 미등록 · 추정)` 으로 카드 본문(OCR 효과문) 기반 **[추정] 차선 추천** · 가려진 칸은 `가려짐` 표시 · 리롤하면 **같은 프레임에서 즉시** 새 카드로 교체 · 선택 후 단일 `증강` 팝업(65284)은 모달로 확정하지 않아 오탐 제거
  - 🖼️ **증강 탭 1초 요약**: `#2 이름 (A) 🟡 킵(무난)` + 쉬운 한 줄 결론 + 효과 요약 한 줄 (출처는 맨 아래 한 번만)
  - 🎯 **지금 집어야 할 기물 체크리스트**(추천 탭 1위 카드 위): `🛒 노릴 기물 체크리스트` → `❌ 미보유` / `✅ 보유` / `🔁 임시·징검다리` + `1. 집기` · `2. 해금` · `3. 배치` 3줄 요약
  - 💊 **접힌 알약 2번째 줄**: `🛒 상점: …` → `🧰 모루: …` → `✨ 증강: #3 … (리롤: #1·#2)` → 기본 `🎯 노릴 기물: 오로라·이블린 | 초밥: 지팡이×3` (단어 중간 잘림 없음)
  - 📍 **미니 배치도 4줄 × 7칸** (`빌드업·해금` 탭) — 역할군(탱커 1행 / 전사 2행 / 전문가 3행 / 원거리 캐리·캐스터 4행 구석) 기반 추천, 정직하게 `역할군 기반 추천 배치 (참고)` 라벨
  - 🛠️ **0인식 원인 수정**: 아이템 창 첫 칸(금색 큐브) 누락(금색 세로줄이 테두리 짝짓기 방해) · 작은 글씨 OCR 전 확대(1~4×: 기물 정보창 `키아나` 308×38·스테이지 636×76·레벨 배지) · 펼친 오버레이 자체 가림(self-occlusion) 감지 · 화면 회전/해상도 변경 시 VirtualDisplay·ImageReader 재생성 · 상태줄에 조각 수 표시(`아이템 N(+조각 M)`)
- **v3.2 (versionCode 5 / versionName "3.2")** — 사용자 실기기 스샷 10장(2048×945)으로 **좌표 재보정 + "17점 무법자 키아나 리롤" 고정/초당 깜빡임 원인 수정 + 접힌 배지 1줄 액션**
  - 🧷 **스티키 상태 + 덱 전환 히스테리시스**: 신호가 빈 프레임(피해량 창 닫힘·모달 가림)은 직전 인식(기물/아이템/조각/특성/스테이지/레벨/골드)을 유지 · 1위 덱은 `+4점 이상 우위` 또는 `2연속 프레임`일 때만 전환 · 새 판/스테이지 하락(4-x→1-x)에서만 초기화
  - 💊 **접힌 배지 두 번째 줄**: `✨ 증강: #1 … (리롤: #3)` / `🧰 집기: …`(모루·조각 모루) / `🛒 집기: …`·`🛒 패스`(상점) / 기본 `초밥: … | 템홀더: … | 해금: …`
  - 🛒 **상점 5칸 이름 OCR(`shop_cards`)**: 65255 실스샷(`니코/올라프/카타리나/케인/케넨`)에서 보정 · Set 19 실제 챔피언 한글 이름 **엄격 일치** → 현재 1위 덱 핵심/궁합 · 템홀더 · 해금 징검다리 기준 구매 추천
  - 🧰 **조각 모루 4지선다(`anvil_cards` 상단 하프 재보정)**: 65263 실스샷(`거인의 허리띠/연습용 장갑/쇠사슬 조끼/곡궁`) → 현재 덱 부족 조각 수요로 순위화
  - 👆 **기물 정보창 OCR(`unit_info_panel`)**: 대기석/보드 기물을 탭했을 때 우측 정보창 이름(65271 `타릭` · 65273 `일라오이`)을 읽어 보유 목록에 **누적(sticky)**
  - 🎯 **피해량 창 ROI 재보정 + 헤더 게이트**: 1열(단일) 패널(65259)·양쪽 열(65265)·빈 왼쪽 열(65261)·모달에 어두워진 패널(65267) 처리 · 상점/점수판/정보창/모달의 오인식 차단
- **v3.1 (versionCode 4 / versionName "3.1")** — v3 기능 전부 + **아이템 · 하위 캐리 · 해금 이행 · 특수 아이템 · 모루 선택 · 증강 리롤 루트**
  - 🎯 **캐리별 3신기 & 초밥집 조각 1·2·3순위**: lolchess guideDeck `slots[].items` 실데이터(기물별 배정) + 제작 조각 차감 + 🧪 조합 가능
  - 🔁 **하위 캐리(템 홀더) → 최종 캐리 이행 플랜**: 보유 기물 우선 + AD/AP/탱커 프로필 매칭(규칙 기반)
  - 🔒 **상위 해금 징검다리 & 진행도**: 실제 Set 19 해금 32종 원문 조건 파싱 + 보유 기물/레벨/특성으로 계산 + 저코 징검다리
  - ✨ **특수 아이템**: 걸작 업그레이드(→ 빛나는 아이템) 1·2·3순위 · 유물 32종/빛나는 아이템 36종 프로필 적합도 · 🛠️ 모루 3지선다 평가(✅ 바로 선택 / 🔄 리롤 고려)
  - 🔀 **증강 슬롯별 `✅ 집기` / `🟡 보험` / `🔄 리롤` + 리롤 우선순위 루트**
- **v3 (versionCode 3 / versionName "3.0")** — v2 기능 전부 + **2D 초상화(챔피언)·아이템 아이콘 자동 템플릿 매칭** 통합
  - `damage_right`/`damage_left` 초상화 → 내 보드 기물(`MatchEngine`) / 상대 보드(`ContestTracker`) 자동 입력
  - `item_bench` 아이콘 → 보유 완성 아이템·조각(`MatchEngine` 조합 칩까지 직결)
  - 피해량 창 헤더 OCR 로 **어느 열이 내 팀인지 판별**(+ 설정 닉네임, 기본 `난쟁이`)
- Kotlin + Android 플랫폼 내장 `org.json` + **Google ML Kit 한국어 OCR** (`text-recognition-korean:16.0.1`)
- `minSdk 26` / `targetSdk 34` / `compileSdk 34`, JDK 17, AGP 8.2.2 / Gradle 8.2
- **컴퓨터 없이 폰만으로 APK 빌드**: GitHub Actions 워크플로 포함 (`.github/workflows/build-apk.yml`)
- **매일 자동 메타 수집**: GitHub Actions 워크플로 포함 (`.github/workflows/daily-meta-update.yml` · 매일 05:00 KST + 수동 Run workflow)
- TFT를 켜지 않아도 **"데모 추천 보기"** 로 8개 시나리오(겹침·빈집·증강 3장·카운터 팁 + v3.1 하위캐리 이행·모루 3지선다)를 바로 테스트 가능

> ✅ **v3.3 빌드 검증 완료** (2026-12-23)
> - `gradle clean testDebugUnitTest assembleDebug` (JDK 17 + Gradle 8.2 + Android SDK 34) → **BUILD SUCCESSFUL, 경고 0**
> - APK `/workspace/downloads/tft-helper-v3.3-debug.apk` = **24,409,716 bytes (약 24.41MB)** · sha256 `78d192b8eadbe78ac24842f0d3b988bc0c944034ab375734d0cf4c648f49a546`
> - `aapt2 dump badging`: `package=com.tfthelper`, **versionCode=6 / versionName=3.3**, `sdkVersion=26`, `targetSdkVersion=34`, `native-code: arm64-v8a, armeabi-v7a`, 라벨 `TFT 메타 도우미`
> - JVM 단위 테스트 **90개 중 89개 통과, 0개 실패, 1개 skip** — v2 `V2LogicTest` 14 + v3 `IconMatchingV3Test` 19 + v3.1 `TransitionV31Test` 14 + v3.2 `RealScreenshotsV32Test` 25 유지 + **v3.3 `RealDeviceV33Test` 18개 신규** (실스샷 픽스처 15장 = `app/src/test/resources/fixtures/v33/`, provenance 포함)

> ✅ **v3.2 빌드 검증 완료** (2026-12-23)
> - `gradle clean testDebugUnitTest assembleDebug` (JDK 17 + Gradle 8.2 + Android SDK 34) → **BUILD SUCCESSFUL, 경고 0**
> - APK `/workspace/downloads/tft-helper-v3.2-debug.apk` = **24,355,976 bytes (약 24.36MB)** · sha256 `997615a17a4bef380ab926178fd3d410fc0f4caa8221db3db8fa53feb1ae4635`
> - `aapt2 dump badging`: `package=com.tfthelper`, **versionCode=5 / versionName=3.2**, `sdkVersion=26`, `targetSdkVersion=34`, `native-code: arm64-v8a, armeabi-v7a`, 라벨 `TFT 메타 도우미`
> - JVM 단위 테스트 **72개 중 71개 통과, 0개 실패, 1개 skip**(v2 라이브 HTML 스냅샷 비교 1건은 스냅샷 파일이 없을 때만 자동 skip) —
>   v2 `V2LogicTest` 14개 유지 + v3 `IconMatchingV3Test` 19개 유지 + v3.1 `TransitionV31Test` 14개 유지 + **v3.2 `RealScreenshotsV32Test` 25개 신규**(실스샷 픽스처 25장 = `app/src/test/resources/fixtures/v32/`, provenance 포함)

> ✅ **v3.1 빌드 검증 완료** (2026-12-23)
> - `gradle clean testDebugUnitTest assembleDebug` (JDK 17 + Gradle 8.2 + Android SDK 34) → **BUILD SUCCESSFUL, 경고 0**
> - APK `/workspace/downloads/tft-helper-v3.1-debug.apk` = **24,324,700 bytes (약 24.3MB)** — v3(24,181,926) 대비 **+142KB**
>   (`item_catalog_19_2.json` 42KB + `meta_comps_cache.json`에 `unit_items`/`unit_stars` 추가 + 코드)
>   · sha256 `5777f12e65e97bfaa6c9c018240a1451c94f02abceca86c448bea5418d16f2cc`
> - `aapt2 dump badging`: `package=com.tfthelper`, **versionCode=4 / versionName=3.1**, `sdkVersion=26`, `targetSdkVersion=34`,
>   `native-code: arm64-v8a, armeabi-v7a`, 라벨 `TFT 메타 도우미`
> - JVM 단위 테스트 **47개 중 46개 통과, 0개 실패, 1개 skip**(v2 라이브 HTML 스냅샷 비교 1건은 스냅샷 파일이 없을 때만 자동 skip) —
>   v2 `V2LogicTest` 14개 유지 + v3 `IconMatchingV3Test` 19개 유지 + v3.1 `TransitionV31Test` 14개

---

## 0-v33. v3.3: 실기기 0인식·오탐·증강 번호 혼선 수정 · 쉬운 증강 설명 · 노릴 기물 체크리스트 · 미니 배치도

### 왜 v3.2 실기기에서 `Lv.- · G- · 기물 0 · 아이템 0 · stage_round 미인식` 이었나 (스크린샷 5장 추적)

1. **오버레이 자체 가림(65282)** — 펼친 패널(x 365~1110, y 0~720)이 `stage_round`(737~1372, 0~75)와 증강 왼쪽 2장을 덮고 MediaProjection 은 오버레이까지 캡처한다.
   → 스테이지 OCR 이 오버레이 글씨를 읽어 실패, 증강은 1장만 읽혀 `증강 1장 감지` 로 무너졌다. **수정**: 오버레이가 덮은 정규화 영역을 분석기에 전달해 `가림(오버레이)` 로 표시하고, 직전 3칸을 유지한다.
2. **증강 모달이 뜬 프레임의 HUD 소실은 정상** — 1-5 증강 선택 중에는 게임이 레벨 배지·골드·피해량 창을 숨기고, 아이템 창은 어두워진다(픽셀 평균 54→35, 금색 테두리 RGB 175→81). 아이템 창 슬롯이 0이 되던 것도 이 때문.
   상태줄의 `아이템 0` 은 **완성 아이템만** 세고 조각(components)은 따로여서 더 비어 보였다 → `아이템 N(+조각 M)` 로 표시.
3. **작은 글씨 OCR 실패(65276/65278)** — 우측 기물 정보창 `키아나` 스트립은 **308×38px(글자 17px)**, 스테이지 `1-3` 은 636×76px(글자 18px). ML Kit 한국어 인식이 이 크기를 자주 놓친다.
   → OCR 전 **1~4× 확대** (`readUnitInfoName` 700px·`readStageRound` 900px·`readLevel/readGold` 240px 목표). DB 에 `키아나`(Qiyana) 가 있는 것은 확인(테스트 고정).
4. **`item_bench` 첫 칸 누락(65278·65284·65271)** — 금색 아이콘(금색 큐브) 내부의 금색 세로줄이 테두리 후보로 끼어들어 `k, k+1` 짝짓기가 깨졌다.
   → 맞은편 테두리를 폭 조건으로 **탐색**하게 수정 → 65278 5/5칸, 65284 10/10칸(채택 7·거부 3), 65271 8칸.
5. **화면 회전 미처리** — `ScreenCaptureController` 가 시작 시 해상도로 VirtualDisplay 를 고정해, 세로(앱)에서 캡처를 시작하고 가로(TFT)로 넘어가면 프레임이 회전·레터박스될 수 있었다.
   → `DisplayManager.DisplayListener` 로 해상도/회전 변경을 감지해 ImageReader 재생성 + `VirtualDisplay.resize/setSurface`.
6. **증강 번호 혼선·오탐(65280·65284)** —
   - v3.2 는 매칭된 이름만 이어 붙여 슬롯을 매겨, DB에 없는 `안전 요원 근무 중` 이 사라지면서 **오른쪽 3번 카드가 `#2`** 로 표시됐다(사용자가 1·2번을 리롤했는데 3번 설명만 계속 뜸).
   - 65284 의 단일 `증강` 선택 팝업에서는 모달 배경 게이트(0.545 < 0.55)가 실패해도, 3.2초 TTL 로 직전 증강이 남아 `✨ 증강: #1 후방 설계도` 오탐.
   → **화면 위치 슬롯(1=왼쪽·2=가운데·3=오른쪽)** + `하나 선택` 헤더/2칸 이상 확인(`AugmentModalConfirm`) + 모달이 바뀌면 **즉시 교체**, 모달이 사라지면 **즉시 삭제**.
7. **`경호대 훈련` vs `안전 요원 근무 중`** — `경호대 훈련`(BodyguardTraining)은 DB에 있어 정상 매칭(A, slowroll 과 fit 불일치로 v3.2 는 바로 `리롤`), `안전 요원 근무 중` 은 `augments_19_2.json`(149개)에 **없다**. → 지어내지 않고 카드 본문 OCR 로 `[추정]` 차선 판단.

### v3.3 수정 내역

| 항목 | 내용 |
|---|---|
| 증강 슬롯 | `AugmentSlotReading(slot 1..3, title, matchedName, effectText, occluded)` · OCR 줄 `boundingBox` 의 가로 위치로 3열 분할 · 카드 하단 문구 제외 |
| 증강 탭 UI | `#N 이름 (S/A/B/C · DB 미등록 · 추정) + ✅ 바로 집기 / 🟡 킵(무난) / 🔄 리롤` · 쉬운 한 줄 결론 · 효과 요약 한 줄 · 출처는 맨 아래 한 번 |
| DB 미등록 fallback | `AugmentFallbackEvaluator`: 전용(챔피언 획득)·경제/운영·전투/방어·아이템/유물/상징 → `[추정]` 결론 (티어 지어내지 않음) |
| 리롤 즉시 반영 | `StateStabilizer`: 모달 확인 프레임은 슬롯·제공 목록을 즉시 교체 · 게이트 실패 프레임은 즉시 삭제 · `gateDark` 만 통과한 가림 프레임만 직전 3칸 유지 |
| 알약 2줄 | `🛒 상점: …` / `🧰 모루: …` / `✨ 증강: #3 … (리롤: #1·#2)` / `🎯 노릴 기물: … | 초밥: …` (30자 제한 · 단어 경계 유지) |
| 추천 탭 | `🛒 노릴 기물 체크리스트`(미보유/보유/임시·징검다리) + `1. 집기 / 2. 해금 / 3. 배치` 요약 (상점 배너 바로 아래) |
| 빌드업·해금 탭 | `📍 미니 배치도 4줄×7칸` 뷰 그리드 + 한 줄 요약 + `역할군 기반 추천 배치 (참고)` 라벨 |
| 진단 | `tvDiagLine`: `프레임 W×H · stage · lv · gold · syn · board · item · aug gate · info · ⚠ 예외` |
| ROI/검출기 | `augment_header` ROI(실측 65269/65280) · `stage_round` 박스에 `1-x` 글씨 포함 확인 · 아이템 슬롯 테두리 짝짓기 탐색 · OCR 확대 |

### v3.3 정직한 한계

- 실기기에서 v3.3 앱을 직접 실행하지 못했다 — 실스샷 픽스처로 픽셀·게이트·파서·안정화·추천을 검증했고, ML Kit 의 실제 읽기는 OCR 결과 줄을 재현해 검증했다. **다음 실기기 스크린샷의 `🔎 진단줄` 로 실제 원인을 바로 확정할 수 있다.**
- `augments_19_2.json` 은 149개만 수록 — `안전 요원 근무 중` 같은 미등록 증강은 `[추정]` 카드 본문 판단(티어·승률 없음). 실기기 OCR 본문이 잘못 읽히면 추정 문구도 부정확할 수 있다.
- 증강 모달이 어두워진 아이템 창(65280/65282)에서는 슬롯이 0 — 직전 스티키(3.2초) 값 유지에 의존한다.
- 아이템 아이콘 2종(금색 큐브 0.797 · 청동 구슬 0.497 · 보라 용 0.384)은 템플릿에 없어 정직하게 거부된다.
- 배치도는 lolchess 슬롯 좌표 데이터가 아니라 **역할군(is_tank/role) 기반 규칙 추천**이다.
- 유물/빛나는 모루 실스샷은 여전히 없어 `anvil_cards` ROI 는 조각 모루(65263) 기준이다.

---

## 0-v32. v3.2: 실스샷 10장 보정 · 깜빡임(스티키/히스테리시스) 수정 · 뭘 집을지 1줄 액션 · 상점/조각 모루/기물 정보창 OCR

### 왜 `S 17점 무법자 키아나 리롤` 로 고정되고 초마다 바뀌었나 (실제 원인)

1. **상태 초기화 버그(주원인)** — v3.1 은 매 프레임 `MlKitFrameAnalyzer` 가 새로 만든 상태로 통째로 교체했다. 피해량 창이 닫히거나(준비 단계·상점) 모달에 가려지거나(모루·증강) 템플릿이 놓친 프레임에서는 `units`/`items` 가 0이 되고,
   점수 공식상 `unit_overlap 0 + item_fit 0 + meta_bonus 12.0 (S티어 15×0.8) + stage_fit 5.0 (1-x 초반·롤 아키타입 중립)` = **정확히 17.00점**이 1위가 된다. 단위 테스트로 재현 고정: `v32_rootCause_emptyFrameFallsBackTo17PointSComp` → `무법자 키아나 리롤 17.0 (unit=0.0 item=0.0 meta=12.0 stage=5.0)`.
   부분 인식이 한 프레임만 들어와도 1위가 갈아타 → **초당 추천이 바뀌는 깜빡임**.
2. **ROI·검출기 보정 문제** — ⓐ `damage_left` ROI 가 패널 왼쪽 밝은 게임 배경(1474~1577px)을 포함해 '내용이 가장 많은 열'이 배경으로 잡힘(65265 좌측 4명 놓침, 대신 하단 배너 조각을 브라움 0.714 로 오채택) ⓑ `damage_right` 가 단일 열 패널(65259)에서 패널 왼쪽 바깥(1761~1777px)을 포함해 헤더 자리를 초상화로 오검출 → **올라프 0명** ⓒ 두 줄이 성급 배지로 맞닿은 행 밴드(87px)가 통째로 거부(65265 2·3행) ⓓ 증강 모달에 가려 어두워진 패널(65267)은 임계값 그대로라 점수 저하 ⓔ 헤더 게이트 부재로 상점(65255)의 케넨 카드 일부를 `우쿨렐레 0.825` 로 **오채택**, 모루 모달(65263)에서 `브라움 0.814`·`이블린 0.744` **오채택** ⓕ `anvil_cards` 는 중앙 추정이었으나 실제 모루는 **화면 상단 하프**(65263) ⓖ `augment_cards` 가 스테이지 2-1/3-2/4-2 에서만 OCR → 증강이 **1-5**에도 뜨는 이 모드(65267/65269)를 놓침.

### v3.2 수정 내역

| 항목 | 내용 |
|---|---|
| 🧷 스티키 상태 (`vision/StateStabilizer.kt`) | 빈 신호 프레임에서 직전 `units/items/components/traits/stage/level/gold` 유지 · 모달성 신호(증강·모루·조각 모루·상점·기물 정보창)는 3.2초 TTL · **탭 기물 누적** · 명시적 `새 판` 또는 스테이지 대분류 하락(4-x→1-x)에서만 초기화 |
| 🎚️ 덱 전환 히스테리시스 (`matcher/CompHysteresis.kt`) | 직전 1위 덱 고정 · 새 1위가 **+4점 이상** 앞서면 즉시 전환, 그 미만이면 **연속 2프레임** 확인 후 전환 (데모 모드에는 미적용) |
| 🎯 피해량 창 검출기 (`vision/BoardIconExtractor.kt`) | **패널 헤더 게이트**(헤더 밴드 짙은 청록 비율 ≥0.70, v3.1 왼쪽 열 크롭 호환 규칙 포함) · 헤더 밴드 마스킹 · 전체 ROI 열 run(폭 8~40%) 중 최적 열 선택 · 맞닿은 행 밴드를 계곡에서 재귀 분할 · 모달에 가린 어두운 패널은 헤더 배경 밝기 배율(scale<0.90)로 내용 임계값 자동 하향 |
| 📐 ROI 재보정 (`assets/roi_profile_2048x945.json`) | `damage_left` [0.770,0.195,0.855,0.700] · `damage_right` [0.878,0.195,0.992,0.700] · `augment_cards` [0.228,0.420,0.820,0.648] (65267/65269) · `anvil_cards` [0.300,0.030,0.980,0.470] (65263 상단 하프) · **신규** `shop_cards` [0.335,0.320,0.995,0.362] · `unit_info_panel` [0.845,0.185,0.995,0.225] · `level_badge` [0.110,0.900,0.145,0.970] · `gold_value` [0.930,0.875,0.985,0.950] · `item_bench` 은 기존 [0.030,0.120,0.160,0.640] 로 1열/2열 모두 검출 확인 |
| 🎚️ 픽셀 게이트 (`vision/VisionGates.kt`) | 증강 모달(dark≥0.55) · 모루 상단 모달(dark≥0.70) · 상점 이름 스트립(dark≥0.70 & bright≥0.015) · 기물 정보창(dark≥0.70 & bright≥0.015) — 실스샷 10장에서 측정한 값 |
| 🛒 상점 구매 가이드 (`guide/ShopPickAdvisor.kt`) | `shop_cards` 엄격 이름 OCR → 슬롯별 점수: 핵심 기물 +100 / 최종 캐리 +90 / 템홀더 후보 +70 / 해금 징검다리 +60 / 목표 덱 궁합 +40 → 0점이면 `🛒 패스` |
| 🧰 조각 모루 4지선다 (`item/ComponentAnvilAdvisor.kt`) | 조각 10종 엄격 일치(2개 이상) → `ItemPriorityAdvisor.componentRanks` 부족 수요로 정렬 → `🧰 집기: …` |
| 👆 기물 정보창 (`unit_info_panel`) | 탭한 기물 이름(타릭·일라오이)을 엄격 OCR → `StateStabilizer` 탭 기물에 누적해 `units` 에 합산 |
| 💊 접힌 배지 1줄 액션 (`guide/PillActionFormatter.kt`) | `✨ 증강: #1 … (리롤: ##)` / `🧰 집기: …` / `🛒 집기: …`·`🛒 패스` / 기본 `초밥: … \| 템홀더: … \| 해금: …` · 추천 탭 상단 `tvPickBanner`에도 상세 표시 |
| 🔇 PvE 오염 방지 | 상대 보드 관찰(`ContestTracker`)은 **상대 닉네임 헤더가 실제로 읽혔을 때만** — 양쪽 헤더가 `가한 피해량` 뿐인 PvE/연습 모드(65265)의 좌측 열을 상대 덱으로 오인하지 않음 |
| 🧪 증강 파서 | 2글자 증강 이름(`돈독`) 정확 일치 허용 · 1글자 특성(`락`) 줄 전체 일치 허용 · 증강 OCR 의 스테이지 제한 제거(픽셀 게이트로 대체) |

### 실스샷 10장 전/후 검출 비교 (v3.1 ROI → v3.2)

| 스샷 | v3.1 결과(구 ROI) | v3.2 결과(새 ROI·검출기) |
|---|---|---|
| 65259 · 1-2 전투, 1열 패널 | damage_right: 박스 1개 → `파이크 0.390` 거부 → **0명** | 박스 1 → **`올라프 0.938`** 채택 (2위 드레이븐 0.741) |
| 65261 · 1-2 전투(좌 빈 열/우 2명) | 우: `나르 0.771`·`올라프 0.875` / 좌: 0박스 | 우: **`나르 0.771`·`올라프 0.875`** / 좌: 헤더는 있으나 박스 0(빈 열) |
| 65265 · 1-4 전투 4v4 | 우: `나르 0.821`·`바드 0.682` (2·3행 놓침) / 좌: **`브라움 0.714` 오채택** 1명 | 우: **`나르 0.821`·`카이사 0.869`·`올라프 0.956`·`바드 0.682`** / 좌: **`릴리아 0.756`·`케넨 0.709`·`나르 0.725`·`올라프 0.697`** |
| 65267 · 증강 3장(패널 어두움) | 우: `카이사 0.802`·`바드 0.802` 채택(2명) | 우: 박스 4 → **`카이사 0.892`·`올라프 0.879`·`바드 0.687`** 채택 · 2행 `올라프 0.583` 거부 · 좌: 패널 없음 |
| 65269 · 깨끗한 증강 3장 | — | 헤더 게이트 통과하나 채택 **0명**(`브라움 0.833`, 2위와 마진 0.033으로 거부) |
| 65255 · 상점 5칸 | 우: `우쿨렐레 0.825` **오채택** + 좌 `바루스 0.754` 거부 | 헤더 청록 0.15 → **패널 없음(0명)** · 상점 이름 OCR: `니코/올라프/카타리나/케인/케넨` |
| 65257 · 1-2 패널 닫힘 | 0명 | 헤더 0.48 → 패널 없음(0명) |
| 65263 · 조각 모루(상단) | 우: **`브라움 0.814`·`이블린 0.744` 오채택** 2명 | 헤더 0.56 → 패널 없음 · 모루 OCR: `거인의 허리띠/연습용 장갑/쇠사슬 조끼/곡궁` |
| 65271 · 기물 정보창 `타릭` | (신규) | 헤더 0.30 → 패널 없음 · 정보창 게이트 통과 → 이름 `타릭` |
| 65273 · 기물 정보창 `일라오이` | (신규) | 헤더 0.14 → 패널 없음 · 정보창 게이트 통과 → 이름 `일라오이` |

**아이템 창**(`item_bench`, ROI 동일) — 65261 `곡궁`(2칸 중 1 거부) · 65263 `곡궁/B.F. 대검/거인의 허리띠`(5칸 중 2 거부) · 65265·65271 `곡궁×2/여신의 눈물/연습용 장갑/B.F. 대검/거인의 허리띠`(8칸 중 2 거부) · 65255 0칸. 거부 2칸은 ① 조각 모루 아이콘(최고 `정의의 손길` 0.796 < 0.80) ② 템플릿에 없는 구슬 아이콘(최고 `쇠사슬 조끼` 0.498) — **0 오채택**.

**조각 모루 4지선다 채점**(65265 벤치 6조각 보유 + `무법자 키아나 리롤` 1위 덱 기준): `#1 거인의 허리띠 (수요 91.3, 타격대의 철퇴/태양불꽃 망토/저녁갑주)` → `#2 쇠사슬 조끼 (72.85)` → `#3 연습용 장갑 (35.55)` → `#4 곡궁 (0.0, 이미 2개 보유)` → 접힌 배지 **`🧰 집기: 거인의 허리띠`**.

**상점 5칸 구매 가이드**(65255 `니코/올라프/카타리나/케인/케넨`): `무법자 키아나 리롤`(all_units 에 케넨) → **`🛒 집기: 케넨`** · `재즈 케일 스미치`(all_units 에 올라프) → **`🛒 집기: 올라프`** · `룰루 애쉬 리롤`(5명 모두 무관) → **`🛒 패스`** · 전체 41덱 순회 시 상점 5명 중 템홀더/최종 캐리 태그 62건 · 해금 징검다리 태그 19건 확인.

### v3.2 정직한 한계

- **실기기/에뮬레이터에서 v3.2 앱을 직접 실행하지는 못했습니다.** JVM 단위 테스트(실스샷 픽스처 25장 픽셀 매칭 + 로직)로 검증했고, ML Kit OCR 의 실제 한국어 읽기(상점 이름·정보창 이름·증강/모루 제목)는 같은 글자가 **스크린샷에 선명히 보임**을 근거로 OCR 결과 줄을 재현해 파서를 검증했습니다.
- **대기석(벤치) 3D 기물 자동 인식은 하지 않습니다.** 3D 모델은 각도·스킨·체력바에 따라 달라 2D 템플릿 매칭의 정확도를 보장할 수 없습니다. 대신 ① 기물을 **탭했을 때 뜨는 정보창 이름 OCR**(`unit_info_panel`, `타릭`·`일라오이` 실스샷 검증) ② **상점 이름 OCR**(`shop_cards`) ③ `damage_left/right` 2D 초상화 ④ `synergy_panel` OCR 이 신뢰할 수 있는 실시간 신호입니다.
- **유물/빛나는 아이템 모루**는 실스샷이 없어 `anvil_cards` 상단 하프 ROI 를 조각 모루(65263) 레이아웃 기준으로만 실측했습니다. 유물 모루가 같은 상단 하프에 뜨면 그대로 동작하지만, 높이/구성이 다르면 추가 보정이 필요합니다.
- **PvE/PvP 구분은 상대 닉네임 OCR 유무로만 추정**합니다(양쪽 헤더가 둘 다 `가한 피해량`). 상대 닉네임 OCR 이 실패하면 PvP 상대 보드 관찰도 빠집니다(점수 계산의 내 보드 인식에는 영향 없음).
- **65267 어두운 패널**에서 2번째 행(`올라프 0.583`)은 거부되어 4명 중 3명만 채택됩니다(정직하게 미채택).
- 접힌 배지는 두 번째 줄이 생겨 폭이 최대 210dp까지 넓어집니다. 사용자가 실제로 두는 위치(하단 중앙 x 0.32~0.53, y 0.70~0.76)는 새 ROI 어느 것과도 겹치지 않음을 단위 테스트로 확인했지만, **알약을 ROI 위로 드래그하면 OCR 을 가릴 수 있습니다**.
- 판단 로직(구매 가이드·조각 모루 순위·증강/모루 선택·히스테리시스)은 모두 규칙 기반 참고이며 공식 승률 통계가 아닙니다.

---

## 0. v3.1: 아이템 · 하위 캐리 이행 · 해금 징검다리 · 특수 아이템/모루 · 증강 리롤 루트

| 항목 | 내용 |
|---|---|
| 데이터 (실제 lolchess) | ① `meta_comps_cache.json` 41덱 중 **40덱**에 guideDeck `slots[].items`/`star` 를 `unit_items`/`unit_stars` 로 보존 (1덱은 현재 로테이션에서 빠져 기물별 배정 없음 → 덱 단위 폴백 + 그 사실 표시) ② `item_catalog_19_2.json` — lolchess `/meta` `itemRefs` 실데이터에서 일반 완성 39 · **유물(isArtifact) 32** · **빛나는 아이템(isRadiant) 36** · 조각 10 · `MasterworkUpgrade`(걸작 업그레이드) 설명 추출. **지어낸 아이템/수치/승률 없음** |
| 🎯 캐리별 3신기 & 초밥 조각 | `item/ItemPriorityAdvisor.kt` — 기물별 슬롯 아이템을 역할(메인 캐리 > 탱커 > 서브 캐리; lolchess `core_units` 순서 + 아이템 능력치)로 분류 → 목표 아이템을 실제 제작 조각으로 분해 → 보유 완성 아이템/조각을 우선순위대로 차감 → 남은 조각 수요를 가중합(역할 × 슬롯 순서)으로 **1·2·3순위** + 🧪 조합 가능 표시 |
| 🔁 하위 캐리 이행 | `guide/TransitionAdvisor.kt` — 목표 아이템 능력치로 프로필(물리/공속 · 마법/마나 · 전사/브루저 · 탱커) 추정 → 1~3코 기물 중 같은 프로필 + 보유 보드/목표 덱 특성 공유 후보를 점수화(**현재 보유 기물 +1000 최우선**) → 홀더 · 대안 · 아키타입별 타이밍(리롤/패스트8/표준) · 교체 시너지 요약 |
| 🔒 해금 징검다리 | `guide/UnlockBridgeAdvisor.kt` — 실제 해금 32종 원문 파싱: 레벨(`level_req`/"N레벨") · "서로 다른 X 또는 Y 챔피언 N명" · "… 별 레벨 총합 N"(성급 미인식 → 보유 기물 최소 1성 합 표시) · "고유 특성이 아닌 특성 N개 이상 활성화"(실제 특성 임계값으로 활성 계산) · "X 배치" · "Y 활성화" 만 자동 측정. 나머지 카운터/장착 조건은 **"그 외 조건(자동 측정 불가 · 직접 확인)"** + **"부분 달성 — 나머지 직접 확인"** 으로 정직하게 표시 |
| ✨ 특수 아이템 | `item/SpecialItemAdvisor.kt` — **걸작 업그레이드**: 실제 목표 3신기 중 빛나는 대응이 있는 것만 [메인 캐리 1번 > 메인 캐리 2번 > 메인 탱커 > 메인 캐리 3번 > 서브 캐리] 순으로 점수화 · **유물/빛나는 아이템 추천**: 실데이터 능력치(`from_desc`)와 아키타입 가중치 내적 → 0~99 적합도 (**공식 승률 아님**) |
| 🛠️ 모루 3~4지선다 | `item/AnvilChoiceEvaluator.kt` — OCR/데모 후보를 유물 32종·빛나는 36종 한국어 이름과 **엄격 일치**로만 매칭(2개 미만이면 무시) → #1..#4 순위 + **메인 캐리 적합도** 기준 **✅ 바로 선택**(≥50) / 🟡 차선 / **🔄 리롤 고려**(<32) · 리롤 불가 시 차선 선택 안내 |
| 🔀 증강 집기/리롤 루트 | `augment/AugmentAdvisor.kt` `planSlots()` — 기존 점수(편집자 티어 + 희귀도·스테이지 + 아키타입 적합도)로 슬롯별 **✅ 집기 / 🟡 보험 / 🔄 리롤** 분류 + 한 줄 루트(예: `#1 냅두고 → #3 먼저 리롤 → 다음 #2 리롤`, `3개 전부 약함 → #3 → #2 → #1 순서대로 리롤 추천`, `#1 바로 선택 추천 (리롤 아껴 두기)`) |
| 오버레이 UI | `추천` 탭 1위 카드에 **한 줄 다음 행동 힌트**(`초밥: … \| 템홀더: … → … \| 해금: …`) · 모루 2개+ 감지 시 상단 배너 · `빌드업·해금` 탭에 ① 캐리별 템/초밥 ② 특수 아이템/모루 선택 ③ 하위 캐리 이행 ④ 해금 징검다리 ⑤ 기존 레벨별 빌드업·배치·대체 기물·해금 원문 · `증강` 탭에 리롤 루트 헤더 + 슬롯별 배지 · 탭 내용은 최대 화면 55% 높이로 제한해 세로 스크롤 |
| OCR (v3.1) | `anvil_cards` ROI 추가(중앙 모달 추정) → `OcrTextParser.parseAnvilOffers` 엄격 일치. **실제 모루 스크린샷이 아직 없어 ROI 는 미보정 휴리스틱**입니다(아래 한계 참고) |

### v3.1 실제 데이터 예시 (데모 시나리오 7: 4-1 · Lv.8 · 보유 구인수의 격노검)

- 1위 덱 `재즈 케일 스미치`(fast8 · 외부 통계 MetaTFT/TFTCodex 평균 4.23 / 4강 56.5%) 기준
- 🎯 캐리: **메인 캐리 케일(마법/마나)** — 구인수의 격노검[✅보유] · 보석 건틀릿[🧪조합가능] · 타격대의 철퇴[부족: 연습용 장갑] / 탱커 요릭 · 서브 캐리 스미치/멜
- 🍣 초밥 조각: **1순위 거인의 허리띠×4 → 2순위 쇠사슬 조끼×3 → 3순위 음전자 망토×2** (수요 90.15 / 72.85 / 57.5)
- 🔁 이행: **템홀더: 바드(3코, 현재 보유 · 목표 덱 기물 · 재즈/신속타격대 공유) → 케일(4코)** · "4-1까지 홀더로 버티고 4-2 8렙 롤다운에서 최종 캐리 확보 즉시 교체" · 탱커 요릭은 이미 보유 → 바로 방어템 몰아주기
- 🔒 해금: **스미치 — 진행 중** (Lv.8/9 미달 · 비고유 특성 활성화 3/9: 재즈·전쟁기계·프론트맨) · 징검다리 직스(1코, 추가 시 비고유 특성 +3) / **케일 — 진행 중** (Lv.8/7 달성 · 펜타킬 또는 신속타격대 3/4명: 요릭·올라프·바드 보유 → 징검다리 직스·카서스·비에고)
- ✨ 걸작 업그레이드: **1순위 케일 구인수의 격노검 → 찬란한 구인수의 격노검**, 2순위 케일 보석 건틀릿 → 찬란한 보석 건틀릿, 3순위 요릭 가고일 돌갑옷 → 찬란한 가고일 돌갑옷
- ✨ 유물(마법 캐리 기준): #1 방한 장갑(59) · #2 루덴의 폭풍(58) · #3 무한한 삼위일체(57) · 탱커: #1 선체분쇄자(67) · #2 은빛 여명(66) · #3 황혼의 방패(66)
- 한 줄 다음 행동: `초밥: 허리띠×4 > 조끼×3 | 템홀더: 바드 → 케일 | 해금: 스미치 Lv.8/9·특성 3/9`

### v3.1 모루 3지선다 · 증강 리롤 루트 예시 (데모 시나리오 8 / 6)

- 모루(유물) 3장 `은빛 여명 / 새벽의 방패 / 금지된 우상` — 1위 덱 `재주꾼 카이사 드레이븐`(메인 캐리 카이사 = 물리/공속)
  → `#1 은빛 여명(유물, 적합 78 · 메인 캐리 적합 78)` · `#2 새벽의 방패(48, 메인 캐리 적합 17)` · `#3 금지된 우상(42, 25)` → **✅ 바로 선택 (리롤 아껴두기)**
- 같은 덱에 순수 탱커 유물 `선체분쇄자 / 불굴 / 새벽의 방패` 만 나온 경우 → 최고 메인 캐리 적합 21 < 32 → **🔄 리롤 고려** (단위 테스트로 검증)
- 증강 3장 `Level Up! / Baron's Lair / Component Buffet` (fast8 · 3-2) → `#1 바로 선택 추천 (리롤 아껴 두기)` · #1 레벨 업!(S) ✅ 집기 · #2 남작의 소굴(S) ✅ 집기 · #3 입맛대로 고르는 부품(A) 🟡 보험

---

## 0-b. v3: 2D 초상화 · 아이템 아이콘 자동 매칭

| 항목 | 내용 |
|---|---|
| 아이콘 출처 | `https://lolchess.gg/meta` `__NEXT_DATA__` 의 **실제 URL**(`championRefs[].imageUrl` 104종 · `itemRefs[].imageUrl` 완성 40 + 조각 10)만 사용 — URL 을 지어내지 않음 |
| 컴팩트 템플릿 | `scripts/build_icon_templates.py` → `assets/icon_templates_19_2.bin` **69,504 bytes** + `icon_templates_19_2.json` 50KB — 템플릿당 8×8 RGB 썸네일 192 bytes (챔피언은 세로 3변형×192) → APK 증가 **<0.1MB** |
| 순수 Kotlin 매처 | `vision/IconTemplateMatcher.kt` (8×8 면적평균 리샘플 → 평균 빼기 → L2 → 코사인 유사도, `score≥minScore` & `score−2위≥minMargin` 일 때만 채택) |
| 검출기 | `vision/BoardIconExtractor.kt` — 피해량 창: 내용 마스크+열/행 밴드로 **초상화 카드 자동 검출**(행 높이 35~47px 애니메이션에도 대응) · 아이템 창: **금색 테두리**(수평선+세로 테두리 열)로 2열×5행 슬롯 복원 · `vision/RgbImage.kt`(안드로이드 Bitmap 불필요) |
| 패널 소유자 판별 | `vision/PanelOwnership.kt` — `damage_header_left/right` ROI 를 OCR 해 설정 닉네임(기본 `난쟁이`, 시작 화면에서 변경 가능)이 어느 쪽 헤더에 있는지로 내 팀 열 판별, 실패 시 실스샷으로 확인된 기본 배치(**우측=내 팀, 좌측=상대**)로 폴백 (`basis` 에 근거 기록) |
| 파이프라인 연결 | `vision/AndroidIconHooks.kt` (PortraitHooks 구현) → `FrameAnalyzer.kt` `MlKitFrameAnalyzer` → `OverlayService.kt` 캡처 모드: 내 팀 초상화 → `DetectedGameState.units` → `MatchEngine` · 상대 초상화 → `OpponentObservation(nickname=헤더에서 읽은 상대 닉네임)` → `ContestTracker` → `CounterAdvisor` · 아이템 창 → `items`/`components` → `MatchEngine`(조합 가능 칩) |
| 임계값(실스샷 튜닝) | 챔피언 `minScore 0.68` / `minMargin 0.07` · 아이템 `minScore 0.80` / `minMargin 0.05` (`icon_templates_19_2.json` 의 `thresholds`) |
| 단위 테스트 | `IconMatchingV3Test` 19개 — 실스샷에서 잘라낸 ROI 픽스처(`app/src/test/resources/fixtures`, 출처는 `provenance.json`)로 검출 개수·채택 목록·점수·오탐 0(216 시너지 화면=슬롯 0)까지 검증 |

### v3 실스샷 검증 결과 (정직)

실제 TFT 모바일 스크린샷 4장(`/workspace/attachments/2026-12-22/`, 2048×945 ×3 + 2048×871 ×1)의 ROI 픽스처로 같은 Kotlin 알고리즘을 돌린 결과:

- **초상화 검출**: 4개 패널에서 23/23개 박스 정확히 검출(220좌 6, 220우 6, 222좌 6, 222우 5 — 222 우측은 애니메이션 중이라 5개·행 높이 35~47px).
- **초상화 인식(채택 11 / 거부 12)**: 임계값 통과 11개는 눈으로 대조해 **전부 정답**(스웨인 0.87·유나라 0.98·브라이어 0.86 · 드레이븐 0.82·카이사 0.88·브라움 0.94·일라오이 0.78·지옥의 우상 0.84 · 세라핀(슈퍼스타) 0.82·케넨 0.70 · 릴리아 0.74).
  거부된 12개 중 다수는 아트가 확대/이동돼 찍힌 경우(예: 220 우 1행 세라핀 슈퍼스타 0.47)·작은 초상화·유사 팔레트여서 **점수/마진 미달로 자동 거부**(오탐 0). 다만 220 우 5행/222 우 3행은 "올라프"로 0.73·마진 0.065 로 아슬아슬하게 거부됐는데, 눈으로 보면 드레이븐 아트와 같아 보여 **유사 팔레트 오인 위험 사례**로 기록합니다.
- **아이템 창**: 220·222·218 세 장 모두 실제 아이템 **10/10 정답**(점수 0.89~0.98): 여신의 눈물·거인의 허리띠·연습용 장갑·쇠사슬 조끼·쓸데없이 큰 지팡이(220/222), 음전자 망토·거인의 허리띠×2·연습용 장갑·여신의 눈물(218 — 871 높이로 위 74px 이 잘린 스크린샷이라 ROI 를 y−74 보정). 소모품 칸(ItemRemover)은 0.53~0.55 로 자동 거부(오탐 0). 216 시너지 화면은 슬롯 0개(오탐 0).
- **검증 못 한 것**: 실기기/에뮬레이터 실행은 하지 못했습니다(폰 없음). ① 헤더 ROI OCR(`damage_header_left/right`)과 실기기에서의 ML Kit 인식 정확도 ② MediaProjection 원본 프레임(스샷은 JPEG 재압축)에서의 점수 분포 ③ 다른 해상도·비율 기기에서의 검출기 동작 — 이 3가지는 코드·JVM 단위테스트까지만 확인된 상태입니다.

---

## 1. v2 기능 요약 (요청 6종 + 우회/카운터)

| # | 기능 | 파일 | 요약 |
|---|---|---|---|
| 1 | 앱 내 일일 메타 자동 갱신 | `meta/MetaUpdater.kt`, `matcher/MetaRepository.kt` | `https://lolchess.gg/meta` HTML 의 `<script id="__NEXT_DATA__">` → `meta_comps_cache.json` 과 같은 스키마로 변환 · `filesDir/meta_comps_cache.json` 원자적 저장 · 24시간에 최대 1회 자동 · 시작 화면 **"메타 최신화"** 수동 버튼/상태 표시 · 실패 시 번들 assets 폴백 |
| 2 | 증강 3개 우선순위 | `augment/AugmentAdvisor.kt`, `assets/augments_19_2.json` | 149개 증강(S 18 / A 95 / B 33 / C 3) — PivotTFT·SeeMeta·TFT Build 19.2b 편집자 티어 + lolchess 한글명·효과·희귀도·등장 스테이지 · OCR(또는 데모) 3장 이름 퍼지 매칭 · 티어+희귀도 짝+아키타입 적합도+스테이지로 1/2/3순위 + 한국어 사유 · 오버레이 **`증강`** 탭 |
| 3 | 빌드업 / 레벨별 / 대체 기물 / 🔒 해금 | `guide/BuildGuide.kt`, `assets/build_guides_19_2.json` | 레벨별 빌드업 플랜(아키타입별 큐레이션, 현재 단계 ▶) · 대체 기물(같은 특성 공유 + 코스트 ±1 자동 추정) · **🔒 해금 기물 32종 실제 조건(lolchess `championRefs[].unlock`)** · 오버레이 **`빌드업·해금`** 탭 |
| 4 | 운영 한 줄 힌트 + 조합 가능 강조 | `guide/TempoAdvisor.kt`, `OverlayService.kt` | 스테이지·레벨·골드·1위 덱 아키타입 → `"🎯 3-2 · Lv.6 슬로우롤 구간 · 50골드 이자 유지하며 3성 리롤 · 골드 32 · 이자 3 유지"` · 카드 상단 **초록 칩 줄**에 `🧪 조합 가능: 쇼진의 창` 강조 |
| 5 | 패시브 겹침 덱 감지 | `contest/ContestTracker.kt` | 닉네임→관찰 기물/특성 메모리 맵(최대 8명) · 덱별 `✅ 빈집` / `⚠️ N명 겹침 (닉네임)` 배지 · 무거운 겹침 1명당 **-5점(최대 -15점)** 페널티(탭 토글) · **"새 판 초기화"**(시작 화면 버튼 · 오버레이 `새 판` · 알림 `새 판`) |
| 6 | 투명도 · 알림 액션 · ML Kit OCR | `OverlayService.kt`, `MainActivity.kt`, `vision/OcrTextProcessor.kt` | 오버레이 **투명도 SeekBar 30~100%**(SharedPreferences 저장 · 실행 중 즉시 반영) · 알림 **`일시정지/재개` · `새 판` · `종료`** · ML Kit 한국어 OCR 로 `stage_round`(2-3/3-2/4-2/5-2) · `level_xp` · `gold_streak` · `synergy_panel`(한글 특성→key) · `augment_cards`(증강 3장) 인식 |
| + | 🔀 빈집 우회 + 🛡️ 구조적 카운터 | `contest/CounterAdvisor.kt`, `assets/external_comp_stats.json` | 현재 아이템/조각/스테이지에 맞으면서 **겹치지 않는** 덱을 보정 점수(원점수 − 겹침 페널티)로 우회 순위 제시 · 관찰된 상대 특성/역할군으로 카운터 팁(방깎·마저깎·치유 감소, 리롤 로비 템포 방어, 후방 물리/마법 캐리 대응) · 외부 통계(MetaTFT/TFTCodex 19.2b)의 평균 순위·4강률·승률·**겹침 시 평균 순위 차이** 참고 표시 · 오버레이 **`우회·카운터`** 탭 |

### 오버레이 카드 구성 (v2)

```
[접힌 배지]  티어 · 점수 · 1위 덱 이름 · ⚠2 / ✅ 빈집
[펼친 카드]
  헤더(드래그) · 메타정보 · ↻ 새로고침 / — 접기 / ✕ 종료
  상태줄   : 모드 · 3-2 · Lv.6 · G32 · 기물 4 · 아이템 2 · 시나리오명
  칩 줄    : 🧪 조합 가능: 쇼진의 창 (초록 강조) · 증강 3장 감지 · 특성 1 · 관찰 상대 2명
  운영 힌트: 🎯 3-2 · Lv.6 슬로우롤 구간 · 50골드 이자 유지하며 3성 리롤 · 골드 32 · 이자 3 유지
  겹침 배지: ⚠️ 2명 겹침 (모정글, Craker) · 관찰 상대 2명   [새 판]
  탭       : [추천] [증강] [빌드업·해금] [우회·카운터]
  ┌ 추천        : Top 3 카드(점수 보정 표시 · ⚠N명/✅ 빈집 태그 · 조합 가능 · 외부 통계 한 줄) + 푸터(피벗 힌트)
  ├ 증강        : 감지된 3장 → #1 [S] 레벨 업! · 프리즘 · 12.6점 + 사유/메모/티어 출처 (증강 화면 감지 시 자동 전환)
  ├ 빌드업·해금 : 📈 레벨별 빌드업(▶현재) · 📍배치 · 🧩슬롯 순 덱 구성 · 🔁 대체 기물 · 🔒 해금 조건
  └ 우회·카운터 : 겹침 페널티 ON/OFF 토글 · 🔀 우회 1~3순위 카드 · 🛡️/⚡/🎯/✨ 카운터 팁 · 면책 문구
```

---

## 2. 폴더 구조

```
tft-helper-android/
├── .github/workflows/build-apk.yml      # 폰만으로 클라우드에서 (단위 테스트 +) debug APK 빌드 + 아티팩트 업로드
├── .github/workflows/daily-meta-update.yml  # 매일 05:00 KST 메타 갱신 + JSON 변경 시 자동 커밋/푸시 (+ 수동 Run workflow)
├── scripts/fetch_meta.py                # lolchess.gg/meta → meta_comps_cache.json (실패 시 기존 캐시 절대 보존)
├── scripts/update_all_meta.py           # fetch 실행 + meta_sync_status.json 기록 (external_comp_stats.json 은 보존)
├── scripts/build_icon_templates.py      # [v3] lolchess 실제 아이콘 URL → 8×8 RGB 컴팩트 템플릿(bin+json) 생성기
├── README_KO.md
├── settings.gradle.kts / build.gradle.kts / gradle.properties
├── gradlew / gradlew.bat / gradle/wrapper/   # Gradle 8.2 wrapper (jar 포함)
├── .gitignore
└── app/
    ├── build.gradle.kts                 # versionCode 4 / versionName 3.1 · ML Kit dep · ARM ABI 필터 · JUnit
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml      # + INTERNET (메타 최신화)
        │   ├── assets/
        │   │   ├── meta_comps_cache.json        # 번들 캐시(세트 19 · 19.2b) — 40덱에 [v3.1] unit_items/unit_stars 포함, daily-meta-update.yml 이 매일 갱신
        │   │   ├── item_catalog_19_2.json        # [v3.1] lolchess itemRefs 실데이터 — 일반 39·유물 32·빛나는 36·조각 10·걸작 업그레이드 설명
        │   │   ├── meta_sync_status.json        # 마지막 메타 동기화 상태(updated_at · patch · comp_count · 외부 통계 보존 여부)
        │   │   ├── meta_comps_19_2.json         # 수기 기본 8덱(통계 포함) — 최종 폴백
        │   │   ├── augments_19_2.json           # [v2] 증강 149종 (티어/희귀도/카테고리/적합도/스테이지/한글 메모/출처)
        │   │   ├── build_guides_19_2.json       # [v2] 🔒해금 32종 · 챔피언 94 · 특성 50 · 레벨 플랜 · 배치 · 대체 규칙
        │   │   ├── external_comp_stats.json     # [v2] MetaTFT/TFTCodex 19.2b 요약 통계(겹침 delta 포함) — 참고용
        │   │   ├── icon_templates_19_2.bin      # [v3] 챔피언 104×3 + 아이템 40 + 조각 10 = 69,504 bytes (8×8 RGB)
        │   │   ├── icon_templates_19_2.json     # [v3] 템플릿 인덱스(이름·출처 URL·offset·임계값·sha256)
        │   │   └── roi_profile_2048x945.json    # 검증 ROI 8개 + [v2] augment_cards + [v3] damage_header_left/right + [v3.1] anvil_cards(미보정 휴리스틱)
        │   └── java/com/tfthelper/
        │       ├── MainActivity.kt              # 권한 · 시작/종료 · 메타 최신화 버튼 · 투명도 SeekBar · 새 판 초기화
        │       ├── meta/MetaUpdater.kt          # [v2] lolchess __NEXT_DATA__ → meta JSON 변환 + 원자적 저장 + 24h 자동
        │       ├── augment/AugmentAdvisor.kt    # [v2] AugmentInfo/AugmentBook · 퍼지 매칭 · 점수화/사유 + [v3.1] planSlots(집기/보험/리롤 루트)
        │       ├── item/ItemCatalog.kt          # [v3.1] item_catalog_19_2.json 파서 · ItemStats(from_desc) · 유물/빛나는 이름 엄격 매칭
        │       ├── item/ItemProfiles.kt         # [v3.1] 아키타입별 능력치 가중치 · 적합도(0~99) · 캐리 프로필 추정
        │       ├── item/ItemPriorityAdvisor.kt  # [v3.1] 캐리별 3신기 · 제작 조각 차감 · 초밥 조각 1·2·3순위 · 🧪 조합 가능
        │       ├── item/SpecialItemAdvisor.kt   # [v3.1] 걸작 업그레이드 우선순위 · 유물/빛나는 아이템 프로필 추천
        │       ├── item/AnvilChoiceEvaluator.kt # [v3.1] 모루 3~4지선다 평가 · ✅ 바로 선택 / 🔄 리롤 고려
        │       ├── guide/BuildGuide.kt          # [v2] 해금/챔피언/특성/레벨 플랜/대체 기물
        │       ├── guide/TransitionAdvisor.kt   # [v3.1] 하위 캐리(템 홀더) → 최종 캐리 이행 플랜(보유 우선 · 프로필 매칭)
        │       ├── guide/UnlockBridgeAdvisor.kt # [v3.1] 실제 해금 조건 파싱 · 진행도 · 징검다리 · 정직한 미측정 표시
        │       ├── guide/NextActionHint.kt      # [v3.1] 추천 1위 카드 한 줄 힌트(초밥 \| 템홀더 \| 해금)
        │       ├── guide/TempoAdvisor.kt        # [v2] 스테이지·레벨·골드 운영 한 줄 힌트
        │       ├── contest/ContestTracker.kt    # [v2] 상대 닉네임→기물/특성 관찰 맵 · 겹침 분석 · 페널티
        │       ├── contest/CounterAdvisor.kt    # [v2] 🔀 빈집 우회 추천 · 🛡️ 구조적 카운터 팁 · 외부 통계
        │       ├── service/OverlayService.kt    # 오버레이 + 4탭 + 칩 + 알림 액션(일시정지/재개·새 판·종료) + 투명도
        │       ├── capture/ScreenCaptureController.kt  # MediaProjection+VirtualDisplay+ImageReader (1500ms)
        │       ├── vision/OcrTextProcessor.kt   # [v2] OcrTextParser(순수) + MlKitOcrEngine + KoreanMlKitOcrHooks(+[v3] readHeaderText, [v3.1] readAnvilOffers)
        │       ├── vision/FrameAnalyzer.kt      # DetectedGameState · [v3.1] 데모 8종(+하위캐리 이행·모루 3지선다) · 헤더 OCR 패널 판별 → 내 보드/상대 보드 라우팅
        │       ├── vision/RgbImage.kt           # [v3] 순수 Kotlin RGB 버퍼 · 면적평균 리샘플
        │       ├── vision/IconTemplateMatcher.kt  # [v3] 8×8 코사인 템플릿 매처(챔피언 변형 3개 · 아이템/조각)
        │       ├── vision/BoardIconExtractor.kt # [v3] 초상화 카드 검출(열/행 밴드) · 아이템 슬롯 검출(금색 테두리)
        │       ├── vision/PanelOwnership.kt     # [v3] 피해량 창 헤더 OCR → 내 팀 열/상대 닉네임 판별(폴백 포함)
        │       ├── vision/AndroidIconHooks.kt   # [v3] Bitmap→RgbImage · assets 로더 · PortraitHooks 구현
        │       ├── vision/RoiProfile.kt         # ROI 로더 (+ AUGMENT_CARDS · [v3] DAMAGE_HEADER_LEFT/RIGHT · [v3.1] ANVIL_CARDS)
        │       └── matcher/                     # MetaModels(+[v3.1] unitItems/unitStars) · MetaMatcher(v1 1:1 포팅 유지) · MetaRepository(v2 filesDir 우선)
        ├── res/layout/                          # activity_main(+[v3] 닉네임 입력) / overlay_panel(4탭·칩·겹침·운영힌트·[v3.1] 모루 배너·스크롤·빌드업 4섹션) / item_comp_card(+[v3.1] 한 줄 힌트)
        ├── res/values/ · res/drawable/          # strings/colors/themes + 칩·탭·우회 카드 배경
        └── test/
            ├── java/com/tfthelper/V2LogicTest.kt          # [v2] JVM 단위 테스트 14개 (유지)
            ├── java/com/tfthelper/IconMatchingV3Test.kt   # [v3] JVM 단위 테스트 19개 (유지)
            ├── java/com/tfthelper/TransitionV31Test.kt    # [v3.1] JVM 단위 테스트 14개
            ├── java/com/tfthelper/TestPng.kt              # [v3] AWT 없이 PNG 픽스처를 읽는 최소 디코더(테스트 전용)
            └── resources/fixtures/                        # [v3] 실스샷 ROI 픽스처 + provenance.json · [v3.1] lolchess_meta_sample.html(MetaUpdater unit_items 검증)
```

---

## 3. 🏆 컴퓨터 없이 폰만으로 APK 만들기 (GitHub Actions — 권장)

컴퓨터가 없어도 GitHub 계정과 안드로이드 폰만으로 설치용 APK 를 만들 수 있습니다.
워크플로우는 **push 또는 수동 실행(`workflow_dispatch`)** 시 JDK 17 + Android SDK 34 로
`./gradlew testDebugUnitTest` → `./gradlew assembleDebug` 를 실행하고
`app/build/outputs/apk/debug/app-debug.apk` 를 **`tft-helper-v2-debug-apk`** 아티팩트로 올립니다.

1. GitHub 저장소 만들기 → 이 폴더 **내용물**(`.github`, `app`, `gradlew`, `*.gradle.kts` …)을 저장소 루트에 올리기
   (저장소 루트에 `gradlew` 와 `.github/workflows/build-apk.yml` 이 바로 보이면 정상).
   - 숨김 폴더 `.github` 가 폰 업로드에서 빠지면: GitHub 웹 → **Add file → Create new file** →
     파일 이름 `.github/workflows/build-apk.yml` 직접 입력 후 내용 붙여넣기 → Commit.
2. **Actions** 탭 → `Build Debug APK` → **Run workflow** (약 3~6분; ML Kit 의존성 다운로드로 v1보다 조금 더 걸림).
3. 완료된 실행 → **Artifacts** → `tft-helper-v2-debug-apk` 다운로드(폰에서는 zip) → 풀면 `app-debug.apk`.
4. 탭해서 설치 → "출처를 알 수 없는 앱 설치" 허용, Play Protect 경고 시 "무시하고 설치"(debug 서명).

> 워크플로우는 `gradle/actions/setup-gradle@v4`(Gradle 8.2)와 wrapper jar 를 함께 사용하며,
> 단위 테스트 중 라이브 lolchess HTML 스냅샷이 필요한 1개 테스트는 스냅샷이 없으면 자동 skip 됩니다.

### 매일 자동 메타 갱신 (Daily TFT Meta Update)

- `.github/workflows/daily-meta-update.yml` 이 **매일 05:00 KST**(`cron: '0 20 * * *'` UTC) 자동 실행되며,
  **Actions 탭 → Daily TFT Meta Update → Run workflow** 로 언제든 수동 실행할 수 있습니다.
- `python3 scripts/update_all_meta.py` 가 `scripts/fetch_meta.py` 를 실행해
  `https://lolchess.gg/meta` → `app/src/main/assets/meta_comps_cache.json` 을 갱신하고,
  `app/src/main/assets/meta_sync_status.json` 에 `updated_at` · `patch` · `comp_count` · 상태 메모를 기록합니다.
- 실패(차단·타임아웃·구조 변경·빈 결과) 시에는 **기존 캐시를 절대 덮어쓰지 않습니다**
  (`fetch_meta.py` 원자적 저장 + `update_all_meta.py` 스냅샷 복원 이중 안전장치).
- `external_comp_stats.json`(MetaTFT/TFTCodex 수기 요약 통계)은 자동 수집 소스가 없어 **수정하지 않고 보존**하며,
  상태 파일의 `external_stats.status = "preserved"` 로 기록합니다.
- JSON 변경이 있을 때만 `github-actions[bot]` 이름으로 커밋/푸시합니다.
- 이 커밋은 `build-apk.yml` 의 `push` 트리거도 함께 동작시킵니다.
- 로컬 테스트: `python3 scripts/update_all_meta.py --dry-run` (실제 파일 기록 없이 상태 JSON 출력)

---

## 4. 폰에서 사용하기

1. **`1. 오버레이 권한 설정`** → "다른 앱 위에 표시" 허용.
2. **`2. 알림 권한 요청`** (Android 13+) → 허용. 알림에 **`일시정지/재개` · `새 판` · `종료`** 버튼이 생깁니다.
3. **`메타 최신화`**: 앱을 열면 24시간에 1회 자동으로 lolchess.gg/meta 를 확인합니다(요청 1회, 15초 타임아웃).
   버튼을 누르면 즉시 최신화하고 `마지막 갱신: 12-22 17:40 · 41덱 · 패치 19.2b` 처럼 표시합니다.
   실패(오프라인·차단·구조 변경)하면 기존 캐시를 그대로 두고 이유를 보여줍니다.
4. **`데모 추천 보기`**: TFT 없이 오버레이 카드의 4개 탭을 모두 테스트. `↻` 로 6개 시나리오 순환:
   1. 드레이븐 오프너 — **⚠️ 2명 겹침 (모정글, Craker)**, 조합 가능 없음, 탱커/물리 캐리 카운터 팁
   2. 진/블라디미르 — ⚠️ 1명 겹침(진장인), **⚡ 리롤 로비** 힌트, ✨ 마법 캐리 대응
   3. 애쉬 리롤 — ⚠️ 1명 겹침(애쉬선점), **🛡️ 지금 조각으로 조합 가능: 최후의 속삭임**
   4. 초반 혼합 — **✅ 빈집**
   5. 하이퍼팝 — **✅ 빈집 · 🧪 조합 가능: 쇼진의 창**(초록 칩)
   6. 증강 선택 3장 (3-2) — **`증강` 탭 자동 전환**: `#1 레벨 업! 12.6점` > `#2 남작의 소굴 11.7점` > `#3 입맛대로 고르는 부품 8.2점`
5. **`3. 화면 캡처 + 오버레이 시작`** → 시스템 캡처 동의 "지금 시작" → TFT 플레이.
   - 캡처 모드는 접힌 배지로 시작, 배지를 탭하면 펼침. 헤더/배지를 끌어 위치 이동.
   - **오버레이 투명도** 슬라이더(30~100%)를 움직이면 실행 중인 오버레이에 즉시 반영·저장됩니다(60~80% 권장).
   - **`새 판 초기화`**(시작 화면 버튼 / 오버레이 `새 판` / 알림 `새 판`)를 누르면 상대 관찰 기록이 지워집니다.
6. **종료**: 오버레이 `✕`, 알림 `종료`, 또는 시작 화면 `오버레이 종료`.

---

## 5. v2 데이터 출처와 정직한 한계

### 증강 데이터 (`assets/augments_19_2.json`, 149종)

| 항목 | 출처 | 비고 |
|---|---|---|
| 티어(S/A/B/C) · 영문 한 줄 메모 | **PivotTFT** `https://www.pivottft.com/augments/` (Set 19 Patch 19.2b, Updated 22 Dec, 354개 중 S 17·A 95·B 195·C 47) | 편집자 티어 |
| S 티어 교차 확인 | **SeeMeta** `https://seemeta.com/en/tft/set-19/augments` (S 18, Updated 21 Dec 2026) · **TFT Build** `https://tft.build/augments/` (S 목록) | 웹 검색 요약 기준 |
| 한글 이름·한글 효과·희귀도·등장 스테이지 | **lolchess.gg** `https://lolchess.gg/augments/set19` (`augmentRefs` 356종) | 실제 게임 데이터 |

- **티어는 편집자 티어이지 Riot 승률 통계가 아닙니다** — Riot은 증강별 승률/픽률을 공개하지 않습니다.
- `Bronze For Life II` 는 lolchess 목록에 없어 SeeMeta 정보만으로 수동 추가했습니다(`tier_sources.seemeta=S`).
- 증강 점수 = 티어 기본점(S 10 / A 7 / B 4.5 / C 2 / 미상 3.5) + 희귀도 짝(스테이지 기대 희귀도 일치 +1.0·인접 +0.4) + 아키타입 적합도(구체 일치 +2.0~2.5 / 전 덱 무난 +0.8) + 등장 스테이지(+0.5 / -0.3). 전부 규칙 기반 참고 점수입니다.

### 🔒 해금 기물 (`assets/build_guides_19_2.json`)

- lolchess **`championRefs[].unlock`** 에 Set 19 해금 기물 32종의 실제 요구 조건(예: `Smeech(스미치)`: `고유 특성이 아닌 특성 9개 이상 활성화 + 요구 사항: 9레벨`, `level: 9`)이 들어 있어 그대로 사용했습니다.
- 롤체지지 가이드 덱(`getGuideDecks`)에는 `slots(champion·star·items)`·`augments` 필드만 있고 **스테이지별 빌드업·대체 기물·배치 좌표 필드는 없습니다**(실제 확인). 그래서
  - 레벨별 빌드업·배치 팁 = 아키타입별 **큐레이션(참고)**
  - 대체 기물 = 같은 특성 공유 + 코스트 ±1 + 덱에 없는 기물 **자동 추정(참고)**
  - 7코스트 해금 기물(Smeech 등)은 코스트 ±1 같은 특성 기물이 없어 대체 후보가 비어 있습니다(정직하게 "대체 후보 없음").

### 겹침·우회·카운터 및 외부 통계

- **겹침 판정**: 상대가 덱 핵심 2개 이상 / 핵심1+궁합1 / 궁합3개 이상이면 **무거운 겹침**(페널티 1명당 -5점, 최대 -15점), 핵심1개 또는 궁합2개 이상이면 배지에만 표시(페널티 없음). `우회·카운터` 탭에서 페널티 ON/OFF 토글(SharedPreferences 저장).
- **우회 추천**: 전체 40덱을 현재 보유 기물/아이템/조각/스테이지로 채점(`MetaMatcher.recommend` 전체) 후 겹침 페널티를 빼고 빈집 덱을 위에서부터 표시. 모두 겹치면 가장 덜 겹치는 덱을 표시합니다.
- **카운터 팁은 구조·특성·아이템 기반 참고 규칙**입니다 — Riot 매치 데이터에는 1:1 라운드 상대별 승률이 없어 **승률 숫자를 지어내지 않습니다**.
  - 전방 탱커/경호대·전쟁기계 → 방어력 감소 `최후의 속삭임`(곡궁+연습용 장갑) · 마법 저항력 감소 `공허의 지팡이`(곡궁+여신의 눈물) · 치유 감소 `모렐로노미콘`(거인의 허리띠+쓸없큰지팡이). 보유 조각으로 바로 조합 가능한 것은 이름을 표시합니다.
  - 하이퍼롤 상대 2명 이상 → 템포 방어 후 4-2 8렙 롤다운
  - 후방 물리/마법 캐리 편중 → 방어템·CC·후방 견제 방향 안내
- **외부 통계(`assets/external_comp_stats.json`)** 는 2026-12-22 웹 검색으로 확인한 **MetaTFT / TFTCodex 19.2b** 요약이며 lolchess 가이드 덱 이름과 근사 매칭한 참고 지표입니다.

| 외부 덱 이름 | 매칭된 lolchess 덱 | 평균 순위 | 4강률 | 승률 | 혼자 vs 2+ 겹침 |
|---|---|---|---|---|---|
| Qiyana & Evelynn Reroll (True Damage) | 무법자 키아나 리롤 (`lc_97635f91dc`) | 4.22 | 56.0% | 13.3% | 4.21 vs 5.25 (**-1.04**) |
| Draven & Braum (Illbeats) | 재주꾼 카이사 드레이븐 (`lc_f989a09ce9`) | 4.22–4.25 | 53.7–54.3% | 16.4–17.2% | - |
| Classical Jhin & Thresh | 클래식 재즈 진 (`lc_7f017db2aa`) | 4.18–4.29 | 53.5–55.7% | 14.7–15.7% | - |
| Juggernaut Ashe | 룰루 애쉬 리롤 (`lc_2de13f9d96`) | 4.17 | 57.9% | 9.3% | - |
| Swiftstriker Kayle | 재즈 케일 스미치 (`lc_9ad9e2d801`) | 4.23 | 56.5% | 9.9% | - |
| Bodyguard Jax & Nasus | 잭스 세라핀 리롤 (`lc_a2aa4a8111`) | 4.29–4.30 | 53.3–53.5% | 17.1–18.5% | - |
| Ionic Spark Jazz Jinx | Ionic Spark 징크스 (`lc_a75926b6c3`) | 4.08–4.35 | 53.2–58.2% | 10.2–14.9% | 3.94 vs 4.37 (**-0.43**) |
| Gu Feng Xayah & Wukong | 고풍 자야 (`lc_760131acc9`) | 4.04–4.19 | 53.9–57.0% | 9.9–11.0% | 4.13 vs 4.44 (**-0.31**) |

### v3.1 데이터 출처와 정직한 한계

- **기물별 슬롯 아이템(`unit_items`/`unit_stars`)**: `meta_comps_cache.json` 41덱 중 40덱에 lolchess guideDeck `slots[].items`/`star` 원문을 보존했습니다(중복 아이템도 순서 그대로, 예: 키아나 정의의 손길×2). 2026-12-23 조회 시 라이브 로테이션에서 빠진 1덱(`lc_f3899d5ee4`, 레넥톤 레나타 리롤)은 기물별 배정이 없어 **덱 단위 `core_items` 폴백 + 노트 표시**로 처리합니다. `MetaUpdater` 가 매일 앱 내에서 갱신할 때도, GitHub 일일 워크플로우의 `scripts/fetch_meta.py` 도 `unit_items`/`unit_stars` 를 함께 생성합니다(기존 스키마/점수 불변 — v1 골든 점수 테스트 유지).
- **`item_catalog_19_2.json`**: 2026-12-23 lolchess.gg `/meta` `__NEXT_DATA__` `itemRefs` 에서 추출한 **실제 데이터** — 일반 완성 39(제작 조각 `compositions`), 유물(`isArtifact`) 32, 빛나는 아이템(`isRadiant`) 36(원본 일반 아이템 `base_key` 100% 매칭), 조각 10, `MasterworkUpgrade` 설명. 능력치는 `fromDesc` 원문 수치를 파싱했습니다. **lolchess 는 유물/빛나는 아이템 승률·픽률 통계를 제공하지 않으므로 적합도는 순수 능력치 가중 규칙 점수(0~99)이며 Riot 공식 통계가 아닙니다.**
- **메인 캐리/탱커 분류**: lolchess `core_units` 순서(롤체지지가 캐리 아이템을 많이 든 기물 우선으로 매긴 순서)를 1차 기준, 아이템 능력치 점수를 2차 기준으로 분류합니다.
- **초밥(조각) 우선순위**: 목표 아이템을 실제 제작 조각으로 분해하고 보유 완성 아이템·조각을 역할 우선순위(메인 캐리 > 탱커 > 서브 캐리)대로 먼저 차감한 **남은 수요**입니다. 조합 조각 정보가 없는 아이템(도적의 장갑 등)은 "조각 정보 없음/제작 불가"로 표시합니다.
- **하위 캐리(템 홀더) 이행**: 보유 보드·특성·코스트·프로필 기반 **규칙 추천**이며 승률 통계가 아닙니다. 보유 기물을 우선(+1000)하고, 없으면 같은 프로필의 1~3코 기물을 추천합니다.
- **해금 징검다리**: 자동 측정 가능한 항목은 레벨 / 서로 다른 특성 기물 수 / 별 레벨 총합(성급 미인식 → 보유 기물 최소 1성 합) / 비고유 특성 활성 수 / 배치 필요 기물 / 활성화 특성뿐입니다. 스킬 사용 횟수·킬·골드·블링·아이템 장착·포지셔닝 같은 진행형 조건은 **원문 그대로 + "그 외 조건(자동 측정 불가 · 직접 확인)" + "부분 달성 — 나머지 직접 확인"** 으로만 표시합니다(달성 단정 안 함). 징검다리 기물은 1~3코 실데이터 기반 규칙 제안입니다.
- **모루(유물/빛나는 아이템) 3~4지선다 OCR**: `anvil_cards` ROI(0.14,0.14,0.86,0.88)는 **실제 모루 선택 스크린샷이 아직 없어 `augment_cards` 모달을 참고한 미보정 휴리스틱**입니다. OCR 은 lolchess 실데이터 유물/빛나는 아이템 한국어 이름과 **엄격 일치**하고 후보가 2개 이상일 때만 채택하므로 일반 아이템·증강·게임 텍스트로는 트리거되지 않습니다(단위 테스트 검증). 실기기에서 모달 위치가 다르면 놓칠 수 있으며, **모루 스크린샷 1장을 받으면 좌표를 확정할 수 있습니다.**
- **모루 리롤 판단**: "바로 선택" 기준은 메인 캐리 적합도 ≥50, "리롤 고려"는 <32인 **경험적 규칙 임계값**입니다(공식 통계 아님).
- **증강 집기/보험/리롤**: 편집자 티어(S/A/B/C) + 희귀도·스테이지 + 아키타입 적합도 점수로 S=집기, C/D·궁합 이탈·저점수=리롤, 나머지=보험으로 나누는 **규칙 휴리스틱**입니다. 리롤 순서는 약한 슬롯 우선(동률이면 뒤 슬롯 먼저)입니다.
- **미검증**: 실기기·에뮬레이터에서 v3.1 오버레이 UI(스크롤 높이 제한·배너·슬롯 배지 렌더링)와 `anvil_cards` OCR 은 실행해 보지 못했습니다.

### OCR(ML Kit) · v3 2D 템플릿 매칭과 남은 한계

- **연결된 것(v2)**: `OcrTextProcessor.kt` — `TextRecognition.getClient(KoreanTextRecognizerOptions…)` + `InputImage.fromBitmap` + `Tasks.await(4초)` 로
  - `stage_round` → `"3-2"` 형태 정규식 파싱
  - `level_xp` → 레벨 1~10
  - `gold_streak` → 골드 0~999
  - `synergy_panel` → 한글 특성명→key(+카운트) · 한글 챔피언명→key
  - `augment_cards` → 증강 이름 **strict 매칭**(정확/부분 포함만, OCR 노이즈 오매칭 방지)으로 3장 → 증강 탭 자동 전환
- **연결된 것(v3)**: `AndroidIconHooks` + `BoardIconExtractor` + `IconTemplateMatcher` — `damage_right`/`damage_left` 초상화(챔피언 104종, 세로 변형 3)와 `item_bench` 아이콘(완성 40 + 조각 10)을 **매 프레임 수 ms 내**(8×8×3=192차원 코사인 × 154 템플릿)에 매칭. 검출 실패/저점수는 조용히 빈 목록(오탐 방지 임계값). `damage_header_left/right` OCR 로 내 팀 열·상대 닉네임 판별(실패 시 우측=내 팀 폴백).
- **한계 / 미검증**: ① 헤더 ROI(`damage_header_left/right` = 0.80~0.88 / 0.923~0.985, y 0.114~0.16)는 실스샷 2장에서 추정한 **휴리스틱**이며 실기기 OCR 동작은 미검증 ② 실스샷 220 우 1행처럼 아트가 확대돼 렌더링된 초상화는 점수가 낮아 거부됨(오인은 아니지만 미검출) ③ 올라프/드레이븐처럼 팔레트가 비슷한 챔피언은 마진이 작아질 수 있음 ④ 실기기/에뮬레이터 실행과 다른 해상도 기기 검증은 못 함.
- `augment_cards` ROI(0.18,0.16,0.82,0.86)는 **휴리스틱**이며 기기/해상도에 따라 미세 조정이 필요할 수 있습니다.
- `anvil_cards` ROI(0.14,0.14,0.86,0.88, status `heuristic_uncalibrated`)도 **미보정 휴리스틱**입니다. `parseAnvilOffers` 는 유물 32종·빛나는 아이템 36종 한국어 이름과 엄격 일치(정확 또는 꼬리표 2자 이하)만 채택하고 2개 미만이면 버립니다.
- `shop_5_slots` ROI 는 v1 과 같이 사용자 결정으로 제외(`pending`).

---

## 6. v1 회귀: 데모 5개 시나리오 골든 점수 (그대로 유지 · 단위 테스트로 검증)

| 시나리오 | 1위 | 2위 | 3위 |
|---|---|---|---|
| 드레이븐 오프너 (3-2, Lv6) | 재주꾼 카이사 드레이븐 **A 56.5** | 비에고 드레이븐 **B 43.25** | [도끼 크레센도] 올라프 **B 37.25** |
| 진/블라디미르 (4-1, Lv8) | 클래식 재즈 진 **A 57.0** | 재즈 징크스미치 **B 47.75** | 알리스타 오로라 **B 37.75** |
| 애쉬 리롤 (3-5, Lv6) | 룰루 애쉬 리롤 **A 69.5** | [안전요원 근무중] 레넥톤 **B 37.25** | 하이퍼팝 직스 세라핀 **B 33.25** |
| 초반 혼합 (2-5, Lv5) | 재주꾼 베인 트페 **B 29.75** | 룰루 애쉬 리롤 **A 29.5** | [도끼 크레센도] 올라프 **B 27.25** |
| 하이퍼팝 (2-5, Lv5) | 하이퍼팝 직스 세라핀 **B 77.25** (조합 가능: 쇼진의 창) | 잭스 세라핀 리롤 **A 49.5** | K/DA 니코 리롤 **B 47.25** |

v2 에서는 시나리오 1~5 에 골드·특성·상대 관찰(시뮬레이션)이 추가되고, 시나리오 6 "증강 선택 3장 (3-2)" 이 더해졌습니다.
겹침 페널티가 켜져 있으면 화면에는 보정 점수가 `51.5점 (-5.0)` 처럼 병기됩니다(원점수는 유지).

---

## 7. 메타 데이터 갱신 규칙

- 우선순위: `filesDir/meta_comps_cache.json`(앱 내 최신 캐시) → `assets/meta_comps_cache.json`(번들 캐시) → `assets/meta_comps_19_2.json`(수기 폴백).
- `MetaUpdater` 는 `https://lolchess.gg/meta` 에 **GET 1회**(15초 타임아웃, 브라우저 User-Agent/Accept-Language)만 보내고, 결과가 `MetaMatcher.validateMetaJson` 을 통과할 때만 임시 파일→rename 으로 원자적 저장합니다. 실패 시 아무 파일도 건드리지 않습니다.
- 자동 확인은 24시간에 최대 1회(`maybeAutoUpdate`), 수동은 시작 화면 **"메타 최신화"** 버튼으로 언제든(실행 중 오버레이에도 즉시 반영).
- PC/Termux 에서 `tft-matcher/fetch_meta.py` 로 번들 캐시를 직접 갱신하는 방법은 v1 과 동일합니다.
- 저장소에서는 GitHub Actions `Daily TFT Meta Update` 워크플로(`scripts/update_all_meta.py`)가 매일 05:00 KST
  `assets/meta_comps_cache.json` 을 갱신해 자동 커밋합니다. 외부 통계(`external_comp_stats.json`)는 수기 요약이라
  자동 갱신하지 않고 보존합니다.

---

## 8. 검증 결과 (실제 실행)

### v3.1 검증 (2026-12-23)

1. **JVM 단위 테스트 47개 중 46개 통과, 0개 실패, 1개 skip** (`gradle clean testDebugUnitTest`, `app/build/test-results/`) — skip 1건은 v2 라이브 HTML 스냅샷 비교(스냅샷 파일이 없을 때만 자동 skip)
   - **[v3.1] `TransitionV31Test` 14개 전부 통과**:
     - `itemPriority_realCompCarriesRecipeBreakdownAndHeldSubtraction`: 무법자 키아나 리롤 — 에블린(메인 캐리·마법/마나) · 에코(탱커) · 키아나/오로라(서브), 라바돈 보유 차감, 내셔의 이빨(허리띠+곡궁 → 곡궁 보유 차감 → 허리띠 부족), 타격대의 철퇴(허리띠+장갑), 초밥 우선순위 수요 내림차순
     - `itemPriority_syntheticCarouselSubtractsHeldComponentsAndMarksCraftable`: 무한의 대검(대검+장갑) 🧪 조합 가능 → 피바라기(대검 부족) → 워모그(허리띠×2) → `초밥: 허리띠×2 > 대검`
     - `transitionAdvisor_prefersOwnedMatchingHoldersForApCarryAndTank`: 재즈 케일 스미치 — 케일(마법/마나)·미보유 → **현재 보유 바드(3코, 목표 덱 기물, 재즈/신속타격대 공유) → 케일** · 요릭(탱커)은 이미 보유 → 바로 템 몰아주기 · fast8 4-2 타이밍
     - `transitionAdvisor_recommendsLowCostHolderWhenNoneOwnedAndMatchesProfile`: 보드가 전부 탱커일 때 물리 캐리(재주꾼 카이사 드레이븐) → 미보유 1~3코 물리 논탱커 홀더 + 대안
     - `unlockBridge_parsesRealSet19UnlockConditionsAndProgress`: 스미치(Lv.8/9 미달 · 비고유 특성 3/9 = 재즈/전쟁기계/프론트맨 · 징검다리) · 케일(Lv.8/7 달성 · 펜타킬/신속타격대 3/4명 = 요릭/올라프/바드 · 징검다리)
     - `unlockBridge_marksUnmeasurableConditionsHonestly`: 알리스타(레벨 충족이지만 장착 조건 미측정 → `부분 달성 — 나머지 직접 확인`, achieved=null) · 소나(레벨 미달 + 카운터 조건 → 진행 중)
     - `specialItems_masterworkRanksMainCarryBeforeTankAndSecondary`: 재주꾼 카이사 드레이븐 — 1순위 카이사 구인수의 격노검→찬란한 구인수의 격노검 · 2순위 카이사 최후의 속삭임 · 3순위 브라움(탱커) 가고일 돌갑옷, 서브 캐리는 그 뒤, 미완성 안내
     - `specialItems_artifactAndRadiantProfileMatching`: 카탈로그 실데이터 개수(유물 32 · 빛나는 36 · 일반 39 · 조각 10, 빛나는→원본 100% 매핑), 물리 캐리 #1 은빛 여명(≥60)·빛나는 #1 찬란한 무한의 대검, 마법 캐리 루덴의 폭풍/리치베인 > 순수 방어 유물, 탱커 상위 생존 유물
     - `anvilChoice_fittingPickNow_mismatchedTankOnlyReroll`: 마법 캐리 덱에 루덴의 폭풍 포함 → **✅ 바로 선택**·#1 루덴의 폭풍(메인 캐리 적합 ≥50) / 순수 탱커 유물(선체분쇄자·불굴·새벽의 방패) → **🔄 리롤 고려**(모두 메인 캐리 적합 <32) / 리롤 불가 → 차선 선택 / 일반 아이템·단일 매칭은 null
     - `ocrStrictAnvilMatching_ignoresNormalGameplayText`: 유물 3종 줄만 통과, 일반 아이템(무한의 대검 등)·증강·스테이지·설명문·긴 잡문은 0건, 꼬리표 2자 이하만 허용
     - `augmentPlan_mixedStrong1AndWeak3_keeps1Rerolls3`: #1 서사적 새로고침(S) ✅ 집기 · #2 무작위 상자 II(B) 🟡 보험 · #3 피냐타(C) 🔄 리롤 → `#1 냅두고 → #3 리롤`
     - `augmentPlan_allWeak_rerollsFrom3First`: 피냐타·전기 충전 II·무법자 머리띠 → 전부 🔄 리롤 · `3개 전부 약함 → #3 → #2 → #1 순서대로 리롤 추천`
     - `augmentPlan_allStrongS_picksImmediatelyWithoutWastingReroll`: 서사적 새로고침·부스터 팩+·남작의 소굴 → 전부 ✅ 집기 · `#1 바로 선택 추천 (리롤 아껴 두기)` · rerollSlots 비어 있음
     - `v31_assetsDemoScenariosAndMetaUpdaterEndToEnd`: 41덱 중 40덱 `unit_items` 보존 · 1덱 폴백 노트 · 데모 8개(시나리오 7 `초밥: … \| 템홀더: 바드 → 케일 \| 해금: 스미치 Lv.8/9·특성 3/9`, 시나리오 8 모루 `은빛 여명` ✅ 바로 선택) · 기존 6개 시나리오 통합 · `MetaUpdater.buildMetaJsonFromHtml` 샘플 HTML → `unit_items.Qiyana` 3개(정의의 손길·밤의 끝자락·정의의 손길 순서/중복 보존) + `unit_stars` 생성 + 스키마 검증 통과
   - 기존 `V2LogicTest` 14개(그중 라이브 HTML 스냅샷 1건만 자동 skip) · `IconMatchingV3Test` 19개 전부 유지 통과 — v1 골든 점수 5개 시나리오 그대로
2. **실제 APK 빌드(v3.1)**: JDK 17 + Gradle 8.2 + Android SDK 34(`platforms;android-34`, `build-tools;34.0.0`) → `clean testDebugUnitTest assembleDebug` **BUILD SUCCESSFUL, 경고 0**
   - `app-debug.apk` **24,324,700 bytes** → `/workspace/downloads/tft-helper-v3.1-debug.apk` (sha256 `5777f12e65e97bfaa6c9c018240a1451c94f02abceca86c448bea5418d16f2cc`)
   - `aapt2 dump badging`: **versionCode 4 / versionName 3.1** / minSdk 26 / targetSdk 34 / native-code `arm64-v8a, armeabi-v7a` / label `TFT 메타 도우미`
   - APK 내부: `assets/item_catalog_19_2.json`(42,176 B) · `meta_comps_cache.json`(84,412 B, v3 대비 +25KB — `unit_items`/`unit_stars`) · `roi_profile_2048x945.json`(3,543 B, `anvil_cards` 포함) + 기존 assets/ML Kit 모델 · dex 에 `ItemPriorityAdvisor`·`SpecialItemAdvisor`·`AnvilChoiceEvaluator`·`TransitionAdvisor`·`UnlockBridgeAdvisor`·`NextActionHint`·`ItemCatalog`·`AnvilVerdict`·`AugmentRerollPlan` 포함 확인
3. **정적 교차 검증**: XML/Kotlin `R.id/string/color/drawable/layout/style` 참조 누락 0, 미사용 v3.1 문자열 0, assets JSON 파싱 검증
4. 빌드용 임시 툴체인(JDK 17 / Gradle 8.2 / Android SDK 34 / Gradle 캐시)·작업 파일은 검증 후 정리했습니다.

### v3.0 검증 (2026-12-22)

1. **JVM 단위 테스트 33개 중 32개 통과 + 1개 skip** (`gradle testDebugUnitTest`, `app/build/test-results/`) — skip 1건은 라이브 HTML 스냅샷이 없을 때만 자동 skip 되는 v2 테스트
   - **[v3] `IconMatchingV3Test` 19개**: 템플릿 라이브러리(104/40/10·69,504 bytes·offset 연속·한글명=메타 별칭 104/104 일치), 특징 벡터(평균 0·단위길이·단색 0벡터), 실스샷 픽스처 검출/매칭(아래 표), 빈 ROI 오탐 0, 패널 소유자 판별(헤더 우측/좌측/폴백·닉네임 추출)
   - `metaUpdater_parsesLiveHtmlToSameSchema`: 2026-12-22 라이브 lolchess HTML 스냅샷 → 변환 결과를 Python `fetch_meta.py` 산출 JSON 과 **41덱 · id/이름/티어/아키타입/핵심·전체 기물/아이템/notes/name_en/source_id/components_hint/aliases 3섹션/source_meta 전부 비교 → 차이 0**
   - `metaUpdater_rejectsPageWithoutNextData`: 차단/오류 페이지 → parse 예외
   - `augmentBook_*` / `augmentAdvisor_*`: 149종·S 18 확인, 영문/한글/오타/노이즈 매칭, 3-2·Fast 8 기준 `Level Up! > Baron's Lair > Component Buffet` 순위와 점수, 알 수 없는 증강 중립 3.0
   - `tempoAdvisor_*`: 3-2 Lv6 slowroll / 4-2 Lv8 fast8 롤다운 / 골드 구간별 문구
   - `contestTracker_*`: `모정글`+`Craker` → `⚠️ 2명 겹침 (모정글, Craker)`, 페널티 10.0, 상한 -15, 페널티 OFF=0, 빈집 `✅ 빈집`, 닉네임 병합·리셋
   - `counterAdvisor_*`: 외부 통계 매칭(Draven & Braum, Qiyana & Evelynn `-1.04`), 빈집 우회 추천, 탱커/리롤 로비/마법 캐리 힌트, `지금 조각으로 조합 가능: 최후의 속삭임`
   - `buildGuide_*`: 해금 32종(Smeech Lv.9), 대체 기물 규칙, 레벨 플랜 현재 단계(6렙 slowroll @3-2, 8렙 fast8 @4-2)
   - `ocrParser_*`: `3-2`·`2-3`, `Lv. 6`/`레벨 8`/`7`, `골드 32`/`54`/`0`, 특성 `하이퍼팝 3/5`·`재주꾼 2`, 챔피언 `카이사`·`드레이븐 2성`, 증강 3장 파싱
   - `v1GoldenScores_stillHold`, `demoScenarios_driveContestPivotCounterAndAugments`
2. **실제 APK 빌드(v3)**: JDK 17 + Gradle 8.2 + Android SDK 34(`platforms;android-34`, `build-tools;34.0.0`) → clean testDebugUnitTest assembleDebug **BUILD SUCCESSFUL**, 경고 0
   - `app-debug.apk` **24,181,926 bytes** → `/workspace/downloads/tft-helper-v3-debug.apk` (sha256 `e6d20b97d339406a5d4b881f2ecb2d6d4ca6fd9b47bb6b2e2c4f5deab7c72cc2`)
   - `aapt2 dump badging`: versionCode 3 / versionName 3.0 / minSdk 26 / targetSdk 34 / native-code arm64-v8a,armeabi-v7a
   - APK 내부: `assets/icon_templates_19_2.bin`(69,504)·`icon_templates_19_2.json`(50,118)·`roi_profile_2048x945.json`(3,016) + v2 assets + ML Kit 한국어 모델, dex 에 `IconTemplateMatcher`·`BoardIconExtractor`·`PanelOwnershipResolver`·`AndroidIconHooks`·`RgbImage`·`IconTemplateLibrary` 포함 확인
   - **실스샷 검증 결과 (Kotlin 매처, JVM 단위테스트로 실행)**:

     | 스크린샷/ROI | 검출 박스 | 채택(임계값 통과) | 거부 |
     |---|---|---|---|
     | 220 damage_left (상대) | 6/6 | 스웨인 0.87 · 유나라 0.98 · 브라이어 0.86 | 3 (럭스 0.66·트리스타나 0.66·카밀 0.50) |
     | 220 damage_right (내 팀) | 6/6 | 릴리아 0.74 | 5 (세라핀 슈퍼스타 0.47 등) |
     | 222 damage_left (상대) | 6/6 | 드레이븐 0.82 · 카이사 0.88 · 브라움 0.94 · 일라오이 0.78 · 지옥의 우상 0.84 | 1 (잔나 0.64) |
     | 222 damage_right (내 팀) | 5/5 | 세라핀(슈퍼스타) 0.82 · 케넨 0.70 | 3 (이즈리얼 0.68·올라프 0.73/마진 0.058·릴리아 0.72/마진 0.050) |
     | 220/222 item_bench | 6+6 슬롯 | 조각 5+5 정답 (여신의 눈물 0.97·거인의 허리띠 0.98·연습용 장갑 0.97·쇠사슬 조끼 0.98·쓸데없이 큰 지팡이 0.98) | 소모품(ItemRemover) 1+1 (0.55) |
     | 218 item_bench (y−74 보정) | 6 슬롯 | 음전자 망토 0.96 · 거인의 허리띠 0.96·0.96 · 연습용 장갑 0.89 · 여신의 눈물 0.96 | 소모품 1 (0.53) |
     | 216 item_bench (시너지 화면) | 0 슬롯 | — | — (오탐 0) |

     → 채택된 초상화 **11/11 눈으로 대조해 정답**, 거부된 12개는 오탐 아님(자동 미채택). 다만 220 우 5행/222 우 3행은 0.73·마진 0.065 로 거부된 것이 눈으로는 드레이븐 아트처럼 보여 **유사 팔레트 위험 사례**로 기록. 헤더 OCR·실기기 실행은 미검증.
3. **정적 교차 검증**: XML/Kotlin 의 `R.id/string/color/drawable/layout/style` 참조 누락 0, 미사용 문자열 0
4. 빌드용 임시 툴체인(JDK/SDK/Gradle 캐시, ~2GB)은 검증 후 삭제했습니다.

---

## 9. 보안 · 정책 안내

- Android 공식 **화면 캡처(MediaProjection)** + **화면 위 정보 표시(SYSTEM_ALERT_WINDOW)** + **ML Kit 온디바이스 OCR** + 하루 1회 이하 lolchess.gg 공개 페이지 GET 만 사용합니다.
- 게임 메모리 열람, 네트워크 패킷 분석, 프로세스 후킹, 루팅/우회, 자동 클릭·자동 입력·매크로·자동 조작은 일절 하지 않습니다.
- 오버레이는 `FLAG_NOT_FOCUSABLE` 로 터치를 게임에 전달하며, 위치 이동·접기/펼치기·탭 전환·새로고침·투명도·종료만 사용자가 조작합니다.
- `allowBackup=false`. 메타 갱신 외의 네트워크 통신은 없고, 관찰 기록(ContestTracker)은 메모리에만 있어 앱을 끄면 사라집니다.
- lolchess.gg 요청은 앱 실행당 24시간에 1회 자동 + 수동 버튼 시 1회, 총 1 GET 뿐입니다. 사이트 약관·robots 정책을 존중하세요.
- 개인 학습·프로토타입용 도우미이며, 라이엇 게임즈·롤체지지와 제휴·승인된 공식 앱이 아닙니다.
