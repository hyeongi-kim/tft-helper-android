# 📱 TFT 메타 도우미 v2 — Android Kotlin 앱

롤토체스(TFT) 모바일 화면을 Android 공식 화면 캡처(`MediaProjection`)로 읽어,
**메타 덱 Top 3 · 증강 우선순위 · 운영 한 줄 힌트 · 빈집 우회/카운터 팁**을 떠 있는 오버레이 카드로 보여주는
개인용 도우미입니다.

- **v2 (versionCode 2 / versionName "2.0")** — v1(0.1.0) 대비 아래 6가지 기능 + 추가 요청(우회/카운터) 통합
- Kotlin + Android 플랫폼 내장 `org.json` + **Google ML Kit 한국어 OCR** (`text-recognition-korean:16.0.1`)
- `minSdk 26` / `targetSdk 34` / `compileSdk 34`, JDK 17, AGP 8.2.2 / Gradle 8.2
- **컴퓨터 없이 폰만으로 APK 빌드**: GitHub Actions 워크플로 포함 (`.github/workflows/build-apk.yml`)
- **매일 자동 메타 수집**: GitHub Actions 워크플로 포함 (`.github/workflows/daily-meta-update.yml` · 매일 05:00 KST + 수동 Run workflow)
- TFT를 켜지 않아도 **"데모 추천 보기"** 로 6개 시나리오(겹침·빈집·증강 3장·카운터 팁)를 바로 테스트 가능

> ✅ **v2 빌드 검증 완료** (2026-12-22)
> - `./gradlew assembleDebug` → **BUILD SUCCESSFUL** · `app/build/outputs/apk/debug/app-debug.apk`
>   = **24,098,478 bytes (약 24.1MB)** — 배포 APK: `/workspace/downloads/tft-helper-v2-debug.apk`
>   (`aapt2 dump badging`: `package=com.tfthelper`, `versionCode=2`, `versionName=2.0`, `sdkVersion=26`,
>   `targetSdkVersion=34`, `INTERNET` 포함 권한 8종, `native-code: arm64-v8a, armeabi-v7a`, 라벨 `TFT 메타 도우미`)
> - ML Kit 한국어 OCR 이 네이티브 라이브러리(ABI당 약 10MB)+모델을 번들하므로 v1(0.95MB)보다 커집니다.
>   4개 ABI 전부 넣으면 약 47.3MB, 실제 폰용 ARM 2개(`arm64-v8a`+`armeabi-v7a`)만 넣어 **24.1MB** 로 줄였습니다.
> - JVM 단위 테스트 **14개 전부 통과** (`./gradlew testDebugUnitTest`) — MetaUpdater 라이브 HTML 파싱은
>   Python `fetch_meta.py` 결과(41덱)와 **전 덱·전 필드·별칭·source_meta 차이 0** 으로 비교 검증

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
├── README_KO.md
├── settings.gradle.kts / build.gradle.kts / gradle.properties
├── gradlew / gradlew.bat / gradle/wrapper/   # Gradle 8.2 wrapper (jar 포함)
├── .gitignore
└── app/
    ├── build.gradle.kts                 # versionCode 2 / versionName 2.0 · ML Kit dep · ARM ABI 필터 · JUnit
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml      # + INTERNET (메타 최신화)
        │   ├── assets/
        │   │   ├── meta_comps_cache.json        # 번들 캐시(세트 19 · 19.2b) — daily-meta-update.yml 이 매일 갱신, 갱신 실패 시 폴백
        │   │   ├── meta_sync_status.json        # 마지막 메타 동기화 상태(updated_at · patch · comp_count · 외부 통계 보존 여부)
        │   │   ├── meta_comps_19_2.json         # 수기 기본 8덱(통계 포함) — 최종 폴백
        │   │   ├── augments_19_2.json           # [v2] 증강 149종 (티어/희귀도/카테고리/적합도/스테이지/한글 메모/출처)
        │   │   ├── build_guides_19_2.json       # [v2] 🔒해금 32종 · 챔피언 94 · 특성 50 · 레벨 플랜 · 배치 · 대체 규칙
        │   │   ├── external_comp_stats.json     # [v2] MetaTFT/TFTCodex 19.2b 요약 통계(겹침 delta 포함) — 참고용
        │   │   └── roi_profile_2048x945.json    # 검증 ROI 8개 + [v2] augment_cards(heuristic 1개)
        │   └── java/com/tfthelper/
        │       ├── MainActivity.kt              # 권한 · 시작/종료 · 메타 최신화 버튼 · 투명도 SeekBar · 새 판 초기화
        │       ├── meta/MetaUpdater.kt          # [v2] lolchess __NEXT_DATA__ → meta JSON 변환 + 원자적 저장 + 24h 자동
        │       ├── augment/AugmentAdvisor.kt    # [v2] AugmentInfo/AugmentBook · 퍼지 매칭 · 점수화/사유
        │       ├── guide/BuildGuide.kt          # [v2] 해금/챔피언/특성/레벨 플랜/대체 기물
        │       ├── guide/TempoAdvisor.kt        # [v2] 스테이지·레벨·골드 운영 한 줄 힌트
        │       ├── contest/ContestTracker.kt    # [v2] 상대 닉네임→기물/특성 관찰 맵 · 겹침 분석 · 페널티
        │       ├── contest/CounterAdvisor.kt    # [v2] 🔀 빈집 우회 추천 · 🛡️ 구조적 카운터 팁 · 외부 통계
        │       ├── service/OverlayService.kt    # 오버레이 + 4탭 + 칩 + 알림 액션(일시정지/재개·새 판·종료) + 투명도
        │       ├── capture/ScreenCaptureController.kt  # MediaProjection+VirtualDisplay+ImageReader (1500ms)
        │       ├── vision/OcrTextProcessor.kt   # [v2] OcrTextParser(순수) + MlKitOcrEngine + KoreanMlKitOcrHooks
        │       ├── vision/FrameAnalyzer.kt      # DetectedGameState(+gold/traits/augmentOffers/opponents) · 데모 6종
        │       ├── vision/RoiProfile.kt         # ROI 로더 (+ AUGMENT_CARDS)
        │       └── matcher/                     # MetaModels · MetaMatcher(v1 1:1 포팅 유지) · MetaRepository(v2 filesDir 우선)
        ├── res/layout/                          # activity_main / overlay_panel(4탭·칩·겹침·운영힌트) / item_comp_card
        ├── res/values/ · res/drawable/          # strings/colors/themes + 칩·탭·우회 카드 배경
        └── test/java/com/tfthelper/V2LogicTest.kt   # [v2] JVM 단위 테스트 14개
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

### OCR(ML Kit)와 아직 남은 선택 기능

- **연결된 것**: `OcrTextProcessor.kt` — `TextRecognition.getClient(KoreanTextRecognizerOptions…)` + `InputImage.fromBitmap` + `Tasks.await(4초)` 로
  - `stage_round` → `"3-2"` 형태 정규식 파싱
  - `level_xp` → 레벨 1~10
  - `gold_streak` → 골드 0~999
  - `synergy_panel` → 한글 특성명→key(+카운트) · 한글 챔피언명→key
  - `augment_cards` → 증강 이름 **strict 매칭**(정확/부분 포함만, OCR 노이즈 오매칭 방지)으로 3장 → 증강 탭 자동 전환
- **아직 선택 기능(기본 비어 있음)**: `damage_right`/`damage_left` 2D 초상화 템플릿 매칭, `item_bench` 아이템 아이콘 템플릿 매칭(`PortraitHooks.Empty`). 그래서 캡처 모드에서는 **아직 내 보드 기물/아이템을 초상화로 읽지 않고**, OCR 로 읽히는 스테이지·레벨·골드·특성·증강 + (템플릿 훅 연결 시) 상대 관찰을 사용합니다. 데모 모드는 모든 데이터를 시뮬레이션으로 채워 4개 탭이 끝까지 동작합니다.
- `augment_cards` ROI(0.18,0.16,0.82,0.86)는 **휴리스틱**이며 기기/해상도에 따라 미세 조정이 필요할 수 있습니다.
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

1. **JVM 단위 테스트 14개 전부 통과** (`./gradlew testDebugUnitTest`, `app/build/test-results/`)
   - `metaUpdater_parsesLiveHtmlToSameSchema`: 2026-12-22 라이브 lolchess HTML 스냅샷 → 변환 결과를 Python `fetch_meta.py` 산출 JSON 과 **41덱 · id/이름/티어/아키타입/핵심·전체 기물/아이템/notes/name_en/source_id/components_hint/aliases 3섹션/source_meta 전부 비교 → 차이 0**
   - `metaUpdater_rejectsPageWithoutNextData`: 차단/오류 페이지 → parse 예외
   - `augmentBook_*` / `augmentAdvisor_*`: 149종·S 18 확인, 영문/한글/오타/노이즈 매칭, 3-2·Fast 8 기준 `Level Up! > Baron's Lair > Component Buffet` 순위와 점수, 알 수 없는 증강 중립 3.0
   - `tempoAdvisor_*`: 3-2 Lv6 slowroll / 4-2 Lv8 fast8 롤다운 / 골드 구간별 문구
   - `contestTracker_*`: `모정글`+`Craker` → `⚠️ 2명 겹침 (모정글, Craker)`, 페널티 10.0, 상한 -15, 페널티 OFF=0, 빈집 `✅ 빈집`, 닉네임 병합·리셋
   - `counterAdvisor_*`: 외부 통계 매칭(Draven & Braum, Qiyana & Evelynn `-1.04`), 빈집 우회 추천, 탱커/리롤 로비/마법 캐리 힌트, `지금 조각으로 조합 가능: 최후의 속삭임`
   - `buildGuide_*`: 해금 32종(Smeech Lv.9), 대체 기물 규칙, 레벨 플랜 현재 단계(6렙 slowroll @3-2, 8렙 fast8 @4-2)
   - `ocrParser_*`: `3-2`·`2-3`, `Lv. 6`/`레벨 8`/`7`, `골드 32`/`54`/`0`, 특성 `하이퍼팝 3/5`·`재주꾼 2`, 챔피언 `카이사`·`드레이븐 2성`, 증강 3장 파싱
   - `v1GoldenScores_stillHold`, `demoScenarios_driveContestPivotCounterAndAugments`
2. **실제 APK 빌드**: JDK 17 + Gradle 8.2(`./gradlew assembleDebug` 및 직접 gradle 모두) + Android SDK 34(`platforms;android-34`, `build-tools;34.0.0`) → **BUILD SUCCESSFUL**, 경고 0
   - `app-debug.apk` **24,098,478 bytes** (ABI 필터로 ARM 2종만; 필터 없을 때 47,260,284 bytes)
   - `aapt2 dump badging`: versionCode 2 / versionName 2.0 / minSdk 26 / targetSdk 34 / INTERNET 포함 / native-code arm64-v8a,armeabi-v7a
   - APK 내부: `assets/augments_19_2.json`(115KB)·`build_guides_19_2.json`(43KB)·`external_comp_stats.json`(3.7KB)·`roi_profile`(2.4KB) + ML Kit 한국어 OCR 모델(`assets/mlkit-google-ocr-models/...Kore_ctc...`) + dex 9개에 `MetaUpdater`·`AugmentAdvisor`·`TempoAdvisor`·`ContestTracker`·`CounterAdvisor`·`OcrTextProcessor`·`MlKitOcrEngine`·`BuildGuide` 클래스 포함 확인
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
