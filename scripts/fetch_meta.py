#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""롤체지지(lolchess.gg) 메타 덱 수집기 → 오프라인 캐시(meta_comps_cache.json).

하이브리드 구조
  fetch_meta.py (가끔 1회 실행)  →  meta_comps_cache.json  →  matcher.py (게임 중 초고속 오프라인 채점)

롤체지지 /meta 페이지는 Next.js 서버사이드 렌더링이라, HTML 안의
<script id="__NEXT_DATA__"> JSON(props.pageProps.dehydratedState.queries)에
아래 데이터가 그대로 들어 있습니다(2026-12-22 확인, 별도 API 호출 불필요).

  - championRefs      : 챔피언 영문 키 / 한글명 / 코스트
  - itemRefs          : 아이템 키 / 한글명 / 조합법(compositions)
  - getGuideDecks     : 가이드 덱 목록 (한글 이름 · 티어 · 기물 · 성급 · 아이템)
  - getMetaDeckExalted: 통계 기반 메타 덱 (패치/시즌/갱신 시각 확인용)

변환 결과는 meta_comps_19_2.json 과 "같은 스키마"이므로 matcher.py 가 그대로 사용합니다.

안전 원칙
  - 기본 1회 GET 요청만 보냅니다(재시도/연속 요청/병렬 요청 없음).
  - 차단(403 등)·타임아웃·구조 변경·빈 결과이면 어떤 파일도 덮어쓰지 않고 원인을 알립니다.
  - 저장은 임시 파일 작성 → os.replace() 원자적 교체로 합니다.

사용 예
  python3 fetch_meta.py                 # 수집 → meta_comps_cache.json 저장
  python3 fetch_meta.py --dry-run       # 수집·변환·요약만, 파일 저장 안 함
  python3 fetch_meta.py --output out.json
  python3 fetch_meta.py --html-file saved.html   # 네트워크 없이 저장된 HTML 파싱(테스트용)

종료 코드: 0 성공 / 2 네트워크·HTTP 오류 / 3 구조 변경·파싱 실패 / 1 그 외
"""

from __future__ import annotations

import argparse
import json
import os
import re
import socket
import sys
import tempfile
import urllib.error
import urllib.request
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Mapping, Optional, Sequence

BASE_DIR = Path(__file__).resolve().parent
if str(BASE_DIR) not in sys.path:
    sys.path.insert(0, str(BASE_DIR))

try:  # 같은 폴더 matcher.py 의 스키마 검증기를 공유한다.
    from matcher import validate_meta_doc
except Exception:  # pragma: no cover - matcher.py 없이 단독 실행하는 경우
    validate_meta_doc = None  # type: ignore[assignment]

SCHEMA_VERSION = 1
DEFAULT_SOURCE_URL = "https://lolchess.gg/meta"
DEFAULT_OUTPUT = BASE_DIR / "meta_comps_cache.json"

# v3.4: 롤체지지 /augments 실제 한국어 이름 매핑(key → name). 있으면 추천/필수 증강 이름에 쓴다.
AUGMENT_NAMES_PATH = BASE_DIR.parent / "app" / "src" / "main" / "assets" / "augment_names_19_2.json"


def _load_augment_names() -> dict[str, str]:
    try:
        doc = json.loads(AUGMENT_NAMES_PATH.read_text(encoding="utf-8"))
        names = doc.get("names") if isinstance(doc, dict) else None
        if isinstance(names, dict):
            return {str(k): str(v) for k, v in names.items() if isinstance(k, str) and isinstance(v, str)}
    except Exception:
        pass
    return {}


AUGMENT_NAMES: dict[str, str] = _load_augment_names()


def _required_augment(deck_name: str, aug_keys: list[str], aug_names: Mapping[str, str]) -> Optional[dict]:
    """가이드 덱 이름 [증강명] · 전용(HeroAugment) · [상징] 근거가 있을 때만 필수 증강을 표시한다."""
    name = (deck_name or "").strip()
    m = re.match(r"^\[([^\]]+)\]\s*(.*)$", name)
    if m:
        bracket = m.group(1).strip()
        if bracket == "상징":
            cand = [k for k in aug_keys if ("Circlet" in k or "Crown" in k or "Emblem" in k)]
            key = cand[0] if cand else (aug_keys[0] if aug_keys else None)
            if key:
                return {
                    "key": key,
                    "name_ko": aug_names.get(key, key),
                    "kind": "emblem",
                    "basis": 'lolchess guideDeck 이름 "[상징] …" + data.augments의 상징(머리띠/왕관) 증강',
                }
        elif aug_keys:
            key = aug_keys[0]
            return {
                "key": key,
                "name_ko": aug_names.get(key, bracket),
                "kind": "hero",
                "basis": f'lolchess guideDeck 이름 "[{bracket}] …" + data.augments[0] (전용 증강)',
            }
    if aug_keys and "HeroAugment" in aug_keys[0]:
        key = aug_keys[0]
        return {
            "key": key,
            "name_ko": aug_names.get(key, key),
            "kind": "hero",
            "basis": "lolchess data.augments[0] = 전용(Hero) 증강",
        }
    return None
DEFAULT_TIMEOUT = 20.0
MIN_COMPS_DEFAULT = 1

USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0 Safari/537.36"
)

NEXT_DATA_RE = re.compile(
    r"<script[^>]*\bid=[\"']__NEXT_DATA__[\"'][^>]*>(.*?)</script>",
    re.IGNORECASE | re.DOTALL,
)

TIER_ORDER = ("S", "A", "B", "C", "D")
TIER_FALLBACK = "B"  # 원본에 티어 표기가 없을 때 사용

# 롤체지지 itemRefs 의 조각 키 → handcrafted JSON/매처와 같은 영문 표기
COMPONENT_DISPLAY: dict[str, str] = {
    "BFSword": "B.F. Sword",
    "TearOfTheGoddess": "Tear of the Goddess",
    "NeedlesslyLargeRod": "Needlessly Large Rod",
    "ChainVest": "Chain Vest",
    "NegatronCloak": "Negatron Cloak",
    "RecurveBow": "Recurve Bow",
    "GiantsBelt": "Giant's Belt",
    "SparringGloves": "Sparring Gloves",
    "Spatula": "Spatula",
    "FryingPan": "Frying Pan",
}

# 롤체지지 내부 키가 커뮤니티/영문 표기와 다른 아이템 → 추가 영문 별칭
ITEM_EXTRA_ALIASES: dict[str, list[str]] = {
    "BlueSentinel": ["Blue Buff"],
    "Guardbreaker": ["Striker's Flail"],
    "RunaansHurricane": ["Kraken's Fury"],
    "ArcaneGauntlet": ["Jeweled Gauntlet"],
    "IronWill": ["Gargoyle Stoneplate"],
    "GuardianAngel": ["Edge of Night"],
    "Redemption": ["Spirit Visage"],
    "LordsEdge": ["Deathblade"],
    "LudensEcho": ["Archangel's Staff"],
    "RedBuffItem": ["Red Buff"],
}

# 캐리 아이템(딜템) 분류용 아이템 스탯 토큰 (itemRefs.fromDesc 기준)
_OFFENSIVE_TOKENS = ("scaleAD", "scaleAP", "scaleAS", "scaleCrit", "scaleDA", "TFTManaRegen")
_DEFENSIVE_TOKENS = ("scaleHealth", "scaleArmor", "scaleMR", "scaleSV", "scaleDR")


class FetchError(RuntimeError):
    """수집/파싱 실패의 공통 상위 예외."""

    exit_code = 3


class NetworkError(FetchError):
    """네트워크 오류 / HTTP 4xx·5xx."""

    exit_code = 2


class ParseError(FetchError):
    """페이지는 받았지만 예상 구조가 아니거나 변환할 덱이 없음."""

    exit_code = 3


# ---------------------------------------------------------------------------
# 1) 가져오기
# ---------------------------------------------------------------------------
def fetch_html(url: str = DEFAULT_SOURCE_URL, timeout: float = DEFAULT_TIMEOUT) -> str:
    """URL 에 정확히 1회 GET 요청을 보내 HTML 문자열을 돌려준다."""
    request = urllib.request.Request(
        url,
        headers={
            "User-Agent": USER_AGENT,
            "Accept": "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8",
            "Accept-Language": "ko-KR,ko;q=0.9,en;q=0.6",
        },
        method="GET",
    )
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            raw = response.read()
            charset = response.headers.get_content_charset() or "utf-8"
            return raw.decode(charset, errors="replace")
    except urllib.error.HTTPError as exc:
        hint = "요청이 차단되었거나 거부되었습니다" if exc.code in (401, 403, 429) else "서버가 오류를 반환했습니다"
        raise NetworkError(f"HTTP {exc.code} {exc.reason} — {hint}.") from exc
    except urllib.error.URLError as exc:
        raise NetworkError(f"네트워크 요청 실패: {exc.reason}") from exc
    except (TimeoutError, socket.timeout) as exc:
        raise NetworkError(f"요청 시간 초과({timeout:g}초).") from exc
    except OSError as exc:
        raise NetworkError(f"연결 오류: {exc}") from exc


# ---------------------------------------------------------------------------
# 2) 페이지 구조 파싱 (__NEXT_DATA__ → dehydratedState.queries)
# ---------------------------------------------------------------------------
def extract_next_data(html: str) -> dict:
    match = NEXT_DATA_RE.search(html or "")
    if not match:
        raise ParseError(
            "페이지에서 __NEXT_DATA__ 스크립트를 찾지 못했습니다. "
            "사이트가 JS 전용으로 바뀌었거나 마크업이 변경되었거나 차단 페이지가 돌아왔을 수 있습니다."
        )
    try:
        data = json.loads(match.group(1))
    except json.JSONDecodeError as exc:
        raise ParseError(f"__NEXT_DATA__ JSON 파싱 실패: {exc}") from exc
    if not isinstance(data, dict):
        raise ParseError("__NEXT_DATA__ 최상위가 객체가 아닙니다.")
    return data


def extract_queries(next_data: Mapping[str, Any]) -> dict[str, Any]:
    """dehydratedState.queries 에서 queryKey[0] → data 로 펼친다."""
    try:
        queries = next_data["props"]["pageProps"]["dehydratedState"]["queries"]
    except (KeyError, TypeError) as exc:
        raise ParseError(
            "__NEXT_DATA__ 안에 props.pageProps.dehydratedState.queries 가 없습니다 (사이트 구조 변경 가능성)."
        ) from exc
    if not isinstance(queries, list) or not queries:
        raise ParseError("dehydratedState.queries 가 비어 있습니다.")

    by_name: dict[str, Any] = {}
    for query in queries:
        if not isinstance(query, dict):
            continue
        key_list = query.get("queryKey")
        state = query.get("state")
        if not isinstance(key_list, list) or not key_list or not isinstance(state, dict):
            continue
        name = key_list[0]
        data = state.get("data")
        if isinstance(name, str) and data is not None:
            by_name[name] = data
    return by_name


# ---------------------------------------------------------------------------
# 3) 변환 도우미
# ---------------------------------------------------------------------------
def _iso_utc_now() -> str:
    return datetime.now(timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")


def _ms_to_iso(ms: Any) -> Optional[str]:
    if isinstance(ms, (int, float)) and ms > 0:
        try:
            dt = datetime.fromtimestamp(ms / 1000.0, tz=timezone.utc).replace(microsecond=0)
            return dt.isoformat().replace("+00:00", "Z")
        except (OverflowError, OSError, ValueError):
            return None
    return None


def _camel_to_words(key: str) -> str:
    text = re.sub(r"([a-z0-9])([A-Z])", r"\1 \2", str(key))
    text = re.sub(r"([A-Z]+)([A-Z][a-z])", r"\1 \2", text)
    return text.replace("_", " ").strip()


def _champ_cost(info: Any) -> int:
    """championRefs.cost[0] = 1성 구매 코스트. 0이면 소환물/특수 유닛."""
    if not isinstance(info, dict):
        return 0
    cost = info.get("cost")
    if isinstance(cost, list) and cost and isinstance(cost[0], (int, float)):
        return int(cost[0])
    return 0


def _is_carry_item(info: Any) -> bool:
    """딜템(캐리 아이템)인지 대략 판별한다. fromDesc 의 스탯 토큰을 센다."""
    if not isinstance(info, dict):
        return False
    from_desc = str(info.get("fromDesc") or "")
    offense = sum(from_desc.count(tok) for tok in _OFFENSIVE_TOKENS)
    defense = sum(from_desc.count(tok) for tok in _DEFENSIVE_TOKENS)
    if offense == 0 and defense == 0:
        # 스탯 토큰이 없으면 설명 문구로 폴백
        desc = str(info.get("desc") or "")
        return sum(desc.count(k) for k in ("공격력", "주문력", "공격 속도", "치명타")) >= 1
    return offense > defense


def _extract_patch_and_set(queries: Mapping[str, Any]) -> tuple[str, Optional[int], Optional[int], Optional[int], Optional[int]]:
    """(patch, patch_number, revision, set_number, season_raw) 추출."""
    exalted = queries.get("getMetaDeckExalted") if isinstance(queries.get("getMetaDeckExalted"), dict) else {}
    guide_data = queries.get("getGuideDecks") if isinstance(queries.get("getGuideDecks"), dict) else {}
    champions_data = queries.get("championRefs") if isinstance(queries.get("championRefs"), dict) else {}

    patch: Optional[str] = None
    patch_number: Optional[int] = None
    revision: Optional[int] = None

    revisions = exalted.get("patchRevisions")
    if isinstance(revisions, list) and revisions and isinstance(revisions[0], dict):
        first = revisions[0]
        if isinstance(first.get("patchVersion"), str) and first["patchVersion"].strip():
            patch = first["patchVersion"].strip()
        if isinstance(first.get("patch"), (int, float)):
            patch_number = int(first["patch"])
        if isinstance(first.get("revision"), (int, float)):
            revision = int(first["revision"])

    if not patch:
        guides = guide_data.get("guides")
        if isinstance(guides, list) and guides and isinstance(guides[0], dict):
            m = re.search(r"(\d+\.\d+[a-z]?)", str(guides[0].get("name") or ""))
            if m:
                patch = m.group(1)

    season_raw: Optional[str] = None
    for candidate in (exalted.get("season"), champions_data.get("season")):
        if isinstance(candidate, str) and candidate.strip():
            season_raw = candidate.strip()
            break
    if not season_raw:
        for deck in guide_data.get("guideDecks") or []:
            if isinstance(deck, dict) and isinstance(deck.get("season"), str) and deck["season"].strip():
                season_raw = deck["season"].strip()
                break

    set_number: Optional[int] = None
    if season_raw:
        m = re.search(r"(\d+)", season_raw)
        if m:
            set_number = int(m.group(1))

    if not patch:
        raise ParseError("패치 버전(patchRevisions.patchVersion)을 확인하지 못했습니다 (사이트 구조 변경 가능성).")
    if set_number is None:
        raise ParseError("시즌(세트) 정보를 확인하지 못했습니다 (사이트 구조 변경 가능성).")
    return patch, patch_number, revision, set_number, season_raw


def _deck_to_comp(
    deck: Any,
    index: int,
    *,
    champ_by_key: Mapping[str, dict],
    item_by_key: Mapping[str, dict],
    seen_ids: set[str],
) -> Optional[dict]:
    """롤체지지 guideDeck 하나를 matcher 스키마의 comp dict 로 변환한다."""
    if not isinstance(deck, dict):
        return None
    data = deck.get("data") if isinstance(deck.get("data"), dict) else {}
    slots = data.get("slots") if isinstance(data.get("slots"), list) else []

    ordered_units: list[str] = []
    slot_by_champ: dict[str, dict] = {}

    for slot in slots:
        if not isinstance(slot, dict):
            continue
        champ = slot.get("champion")
        if not isinstance(champ, str) or not champ.strip():
            continue
        champ = champ.strip()
        info = champ_by_key.get(champ)
        if info is not None and _champ_cost(info) <= 0:
            # 0코스트 소환물/특수 유닛(지옥의 우상, 봉고, 라칸 분신 등)은 보드 기물에서 제외
            continue
        if champ not in slot_by_champ:
            slot_by_champ[champ] = slot
            ordered_units.append(champ)
        else:
            prev = slot_by_champ[champ]
            merged_items = list(prev.get("items") or []) + list(slot.get("items") or [])
            slot_by_champ[champ] = {**prev, "items": merged_items}

    if not ordered_units:
        return None

    candidates: list[dict] = []
    for order, champ in enumerate(ordered_units):
        slot = slot_by_champ[champ]
        item_keys = [x for x in (slot.get("items") or []) if isinstance(x, str) and x in item_by_key]
        info = champ_by_key.get(champ)
        star = slot.get("star") if isinstance(slot.get("star"), int) else 0
        carry_items = sum(1 for key in item_keys if _is_carry_item(item_by_key.get(key)))
        candidates.append(
            {
                "champ": champ,
                "items": item_keys,
                "carry_items": carry_items,
                "star": star,
                "cost": _champ_cost(info),
                "order": order,
            }
        )

    # 핵심 기물 = 캐리 아이템을 많이 든 기물 우선, 다음 아이템 수·성급·코스트·슬롯 순
    ranked = sorted(
        candidates,
        key=lambda c: (-c["carry_items"], -len(c["items"]), -c["star"], -c["cost"], c["order"]),
    )

    core = [c for c in ranked if c["items"]][:3]
    if len(core) < 3:
        for c in ranked:
            if c in core:
                continue
            if c["star"] >= 3:
                core.append(c)
            if len(core) >= 3:
                break
    if len(core) < 3:
        for c in ranked:
            if c not in core:
                core.append(c)
            if len(core) >= 3:
                break

    core_units = [c["champ"] for c in core]
    core_items: list[str] = []
    for c in core:
        for item_key in c["items"]:
            if item_key not in core_items:
                core_items.append(item_key)
            if len(core_items) >= 3:
                break
        if len(core_items) >= 3:
            break

    components_hint: dict[str, Optional[list[str]]] = {}
    for item_key in core_items:
        recipe = (item_by_key.get(item_key) or {}).get("compositions")
        if isinstance(recipe, list) and recipe:
            components_hint[item_key] = [COMPONENT_DISPLAY.get(c, _camel_to_words(c)) for c in recipe]
        else:
            components_hint[item_key] = None

    # v3.1: 기물별 실제 슬롯 아이템/성급 보존 (캐리별 3신기 · 초밥 조각 · 하위캐리 이행용)
    #  - slots[].items 원문 순서·중복을 그대로 유지한다 (예: 키아나 정의의 손길×2)
    unit_items: dict[str, list[str]] = {}
    unit_stars: dict[str, int] = {}
    for c in candidates:
        if c["items"]:
            unit_items[c["champ"]] = list(c["items"])
        if c["star"] > 0:
            unit_stars[c["champ"]] = c["star"]

    name = str(deck.get("name") or "").strip() or f"롤체지지 덱 {index + 1}"
    tier_raw = str(deck.get("tier") or "").strip().upper()
    tier = tier_raw if tier_raw in TIER_ORDER else TIER_FALLBACK

    has_3star = any(c["star"] >= 3 for c in candidates)
    archetype = "slowroll" if ("리롤" in name or has_3star) else "fast8"
    playstyle = "Slow Roll" if archetype == "slowroll" else "Fast 8"

    raw_id = str(deck.get("teamBuilderKey") or "").strip().lower()
    base_id = "lc_" + (re.sub(r"[^a-z0-9]", "", raw_id)[:10] or f"deck{index + 1:02d}")
    comp_id = base_id
    suffix = 1
    while comp_id in seen_ids:
        suffix += 1
        comp_id = f"{base_id}_{suffix}"
    seen_ids.add(comp_id)

    note_bits = ["롤체지지(lolchess.gg) 가이드 덱 자동 수집"]
    if str(deck.get("tag") or "").lower() == "hot":
        note_bits.append("HOT 덱")
    board_cost = deck.get("cost")
    if isinstance(board_cost, (int, float)):
        note_bits.append(f"보드 총 코스트 {int(board_cost)}")
    note_bits.append(f"주력 캐리: {', '.join(core_units)}")
    if not deck.get("tier"):
        note_bits.append(f"원본 티어 표기 없음 → {TIER_FALLBACK}로 처리")
    note_bits.append("운영 성향은 3성 기물 여부로 추정")

    # v3.4: lolchess guideDeck data.augments (추천 증강 key + 한국어 이름 + 필수 증강 근거)
    aug_keys = [str(x).strip() for x in (data.get("augments") or []) if isinstance(x, str) and x.strip()]
    aug_ko = [AUGMENT_NAMES.get(k, k) for k in aug_keys]
    out = {
        "id": comp_id,
        "name_ko": name,
        "name_en": " / ".join(core_units),
        "tier": tier,
        "playstyle": playstyle,
        "archetype": archetype,
        "avg_place": None,
        "top4_rate": None,
        "core_units": core_units,
        "all_units": ordered_units,
        "core_items": core_items,
        "components_hint": components_hint,
        "unit_items": unit_items,
        "unit_stars": unit_stars,
        "augments": aug_keys,
        "augments_ko": aug_ko,
        "notes_ko": " · ".join(note_bits),
        "source_id": str(deck.get("teamBuilderKey") or "") or None,
    }
    req = _required_augment(name, aug_keys, AUGMENT_NAMES)
    if req is not None:
        out["required_augment"] = req
    return out


def _build_aliases(champions: Sequence[Any], items: Sequence[Any], comps: Sequence[Mapping[str, Any]]) -> dict:
    unit_aliases: dict[str, list[str]] = {}
    for champ in champions:
        if not isinstance(champ, dict):
            continue
        key = champ.get("key")
        if not isinstance(key, str) or not key:
            continue
        alts: list[str] = []
        ko = champ.get("name")
        if isinstance(ko, str) and ko and ko != key:
            alts.append(ko)
        unit_aliases[key] = alts

    used_items = {item for comp in comps for item in (comp.get("core_items") or [])}
    item_aliases: dict[str, list[str]] = {}
    for item in items:
        if not isinstance(item, dict):
            continue
        key = item.get("key")
        if not isinstance(key, str) or not key:
            continue
        if not (item.get("isNormal") or key in used_items):
            continue
        alts = []
        ko = item.get("name")
        if isinstance(ko, str) and ko and ko != key:
            alts.append(ko)
        for extra in ITEM_EXTRA_ALIASES.get(key, []):
            if extra not in alts:
                alts.append(extra)
        item_aliases[key] = alts

    ko_by_key = {it.get("key"): it.get("name") for it in items if isinstance(it, dict)}
    component_aliases: dict[str, list[str]] = {}
    for comp_key, display in COMPONENT_DISPLAY.items():
        alts = []
        ko = ko_by_key.get(comp_key)
        if isinstance(ko, str) and ko and ko != display:
            alts.append(ko)
        component_aliases[display] = alts

    return {"units": unit_aliases, "items": item_aliases, "components": component_aliases}


# ---------------------------------------------------------------------------
# 4) 문서 생성
# ---------------------------------------------------------------------------
def build_meta_doc_from_next_data(
    next_data: Mapping[str, Any],
    *,
    source_url: str,
    fetched_at: str,
) -> dict:
    queries = extract_queries(next_data)

    champion_data = queries.get("championRefs")
    champions = champion_data.get("champions") if isinstance(champion_data, dict) else None
    if not isinstance(champions, list) or not champions:
        raise ParseError("championRefs.champions 목록이 없거나 비어 있습니다 (사이트 구조 변경 가능성).")

    item_data = queries.get("itemRefs")
    items = item_data.get("items") if isinstance(item_data, dict) else None
    if not isinstance(items, list) or not items:
        raise ParseError("itemRefs.items 목록이 없거나 비어 있습니다 (사이트 구조 변경 가능성).")

    guide_data = queries.get("getGuideDecks")
    guide_decks = guide_data.get("guideDecks") if isinstance(guide_data, dict) else None
    if not isinstance(guide_decks, list) or not guide_decks:
        raise ParseError("getGuideDecks.guideDecks 목록이 없거나 비어 있습니다 (사이트 구조 변경 가능성).")

    patch, patch_number, revision, set_number, season_raw = _extract_patch_and_set(queries)
    patch_base = re.sub(r"[a-z]+$", "", patch)

    champ_by_key = {c["key"]: c for c in champions if isinstance(c, dict) and isinstance(c.get("key"), str)}
    item_by_key = {i["key"]: i for i in items if isinstance(i, dict) and isinstance(i.get("key"), str)}

    comps: list[dict] = []
    seen_ids: set[str] = set()
    for index, deck in enumerate(guide_decks):
        comp = _deck_to_comp(
            deck,
            index,
            champ_by_key=champ_by_key,
            item_by_key=item_by_key,
            seen_ids=seen_ids,
        )
        if comp is not None:
            comps.append(comp)

    if not comps:
        raise ParseError("guideDecks 에서 변환할 수 있는 덱이 0개입니다 (구조 변경 가능성).")

    aliases = _build_aliases(champions, items, comps)

    exalted = queries.get("getMetaDeckExalted") if isinstance(queries.get("getMetaDeckExalted"), dict) else {}
    exalted_body = exalted.get("metaDeckExalted") if isinstance(exalted.get("metaDeckExalted"), dict) else {}
    source_meta: dict[str, Any] = {
        "patch_number": patch_number,
        "revision": revision,
        "season_raw": season_raw,
        "stats_updated_at": _ms_to_iso(exalted_body.get("updatedAt")),
        "stats_matches": exalted_body.get("matches"),
        "stats_source_days": exalted_body.get("sourceDays"),
        "stats_shard": exalted_body.get("shard"),
        "guide_decks_in_source": len(guide_decks),
    }

    doc: dict[str, Any] = {
        "schema_version": SCHEMA_VERSION,
        "patch": patch,
        "patch_base": patch_base,
        "set": set_number,
        "set_name_ko": f"세트 {set_number}",
        "region": "KR",
        "fetched_at": fetched_at,
        "source_url": source_url,
        "source": "lolchess.gg /meta (__NEXT_DATA__ · dehydratedState.queries · getGuideDecks)",
        "source_meta": source_meta,
        "data_note_ko": (
            "롤체지지 /meta 페이지의 서버사이드 JSON 에서 자동 생성한 캐시입니다. "
            "가이드 덱(getGuideDecks)을 매처 스키마로 변환했고, 통계 기반 덱(getMetaDeckExalted)은 "
            "코어 기물 구성이 달라 직접 연결하지 않아 avg_place/top4_rate 는 null 입니다"
            "(null 이면 매처가 티어 중심으로 채점)."
        ),
        "aliases": aliases,
        "comps": comps,
    }
    return doc


def build_meta_doc(html: str, *, source_url: str, fetched_at: str) -> dict:
    next_data = extract_next_data(html)
    return build_meta_doc_from_next_data(next_data, source_url=source_url, fetched_at=fetched_at)


def check_doc_valid(doc: Mapping[str, Any], min_comps: int = MIN_COMPS_DEFAULT) -> tuple[bool, str]:
    if validate_meta_doc is not None:
        ok, msg = validate_meta_doc(doc)
        if not ok:
            return False, msg
    comps = doc.get("comps")
    if not isinstance(comps, list) or len(comps) < min_comps:
        return False, f"수집된 덱이 {len(comps) if isinstance(comps, list) else 0}개로 최소 기준({min_comps}개)에 못 미칩니다"
    return True, f"덱 {len(comps)}개 · 패치 {doc.get('patch')} · 세트 {doc.get('set')}"


# ---------------------------------------------------------------------------
# 5) 저장 (원자적 교체)
# ---------------------------------------------------------------------------
def save_doc_atomic(doc: Mapping[str, Any], output_path: str | Path) -> Path:
    target = Path(output_path)
    target.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=target.name + ".", suffix=".tmp", dir=str(target.parent))
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            json.dump(doc, handle, ensure_ascii=False, indent=2)
            handle.write("\n")
        try:
            os.chmod(tmp_name, 0o644)  # mkstemp 는 0600 이므로 일반 파일 권한으로 맞춘다
        except OSError:
            pass
        os.replace(tmp_name, target)
    except BaseException:
        try:
            os.unlink(tmp_name)
        except OSError:
            pass
        raise
    return target


# ---------------------------------------------------------------------------
# 6) CLI
# ---------------------------------------------------------------------------
def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="fetch_meta.py",
        description="롤체지지(lolchess.gg) /meta 페이지에서 메타 덱을 가져와 meta_comps_cache.json 으로 저장합니다.",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog=(
            "예시:\n"
            "  python3 fetch_meta.py\n"
            "  python3 fetch_meta.py --dry-run\n"
            "  python3 fetch_meta.py --output meta_comps_cache.json --timeout 20\n"
            "  python3 fetch_meta.py --html-file saved_meta.html --dry-run\n"
        ),
    )
    parser.add_argument("--source", metavar="URL", default=DEFAULT_SOURCE_URL, help=f"수집 URL (기본: {DEFAULT_SOURCE_URL})")
    parser.add_argument("--output", metavar="PATH", default=str(DEFAULT_OUTPUT), help="저장할 캐시 파일 경로")
    parser.add_argument("--dry-run", action="store_true", help="수집·변환·요약만 하고 파일은 쓰지 않음")
    parser.add_argument("--timeout", type=float, default=DEFAULT_TIMEOUT, metavar="SEC", help="HTTP 타임아웃(초)")
    parser.add_argument("--html-file", metavar="PATH", help="네트워크 대신 저장된 HTML 파일을 파싱 (테스트/디버그용)")
    parser.add_argument("--min-comps", type=int, default=MIN_COMPS_DEFAULT, metavar="N", help="저장을 허용할 최소 덱 수 (기본 1)")
    parser.add_argument("--quiet", action="store_true", help="요약 출력 생략")
    return parser


def _print_summary(doc: Mapping[str, Any], output_path: Path, *, dry_run: bool) -> None:
    comps = doc.get("comps") or []
    tier_counts = Counter(str(c.get("tier") or "-") for c in comps)
    ordered_tiers = [t for t in TIER_ORDER if tier_counts.get(t)] + sorted(
        t for t in tier_counts if t not in TIER_ORDER
    )
    tier_text = ", ".join(f"{t} {tier_counts[t]}" for t in ordered_tiers)

    print("롤체지지 메타 덱 수집 결과")
    print(f"  출처        : {doc.get('source_url')}")
    rev = (doc.get("source_meta") or {}).get("revision")
    rev_text = f" (revision {rev})" if rev is not None else ""
    print(f"  패치 / 세트 : {doc.get('patch')}{rev_text} · 세트 {doc.get('set')}")
    print(f"  수집 시각   : {doc.get('fetched_at')}")
    print(f"  덱 수       : {len(comps)}개 ({tier_text})")
    print("  예시:")
    for comp in comps[:5]:
        print(
            f"    [{comp.get('tier')}] {comp.get('name_ko')} · 핵심: {', '.join(comp.get('core_units') or [])}"
            f" · 아이템: {', '.join(comp.get('core_items') or []) or '(없음)'}"
        )
    if dry_run:
        print(f"  [dry-run] 파일을 쓰지 않았습니다. 저장 예정 경로: {output_path}")
    else:
        print(f"  [저장 완료] {output_path}")


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = build_arg_parser()
    args = parser.parse_args(argv)
    output_path = Path(args.output)

    try:
        if args.html_file:
            path = Path(args.html_file)
            try:
                html = path.read_text(encoding="utf-8", errors="replace")
            except OSError as exc:
                raise NetworkError(f"HTML 파일을 읽지 못했습니다({path}): {exc}") from exc
            source_url = args.source if args.source != DEFAULT_SOURCE_URL else path.resolve().as_uri()
        else:
            source_url = args.source
            html = fetch_html(source_url, timeout=args.timeout)

        fetched_at = _iso_utc_now()
        doc = build_meta_doc(html, source_url=source_url, fetched_at=fetched_at)

        ok, msg = check_doc_valid(doc, min_comps=args.min_comps)
        if not ok:
            raise ParseError(f"생성한 문서가 검증을 통과하지 못했습니다: {msg}")

        if not args.dry_run:
            saved = save_doc_atomic(doc, output_path)
            output_path = saved

        if not args.quiet:
            _print_summary(doc, output_path, dry_run=args.dry_run)
        return 0

    except FetchError as exc:
        print(f"[수집 실패] {exc}", file=sys.stderr)
        if output_path.exists():
            print(f"기존 파일은 그대로 두었습니다: {output_path}", file=sys.stderr)
        else:
            print("캐시 파일을 만들지 않았습니다. matcher.py 는 내장 기본 데이터로 계속 동작합니다.", file=sys.stderr)
        return exc.exit_code
    except Exception as exc:  # noqa: BLE001 - 예상 못 한 오류도 캐시를 건드리지 않고 종료
        print(f"[오류] {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
