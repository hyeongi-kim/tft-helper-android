#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v3: 2D 초상화(챔피언) + 아이템 아이콘 컴팩트 템플릿 생성기.

`https://lolchess.gg/meta` HTML 의 `__NEXT_DATA__` 안에 들어 있는 **실제 아이콘 URL**
(championRefs[].imageUrl / itemRefs[].imageUrl)만 사용한다(URL 을 지어내지 않는다).

무엇을 만드는가
  1) `icon_templates_19_2.bin`  — 템플릿마다 8×8 RGB 썸네일(192 bytes)의 연속 바이너리
     · 챔피언(104): 세로 크롭 변형 3개 × 192 bytes (게임 내 피해량 창 초상화의 세로 정렬 흔들림 대응)
       변형 = 원본 아트의 세로 [0%..62%], [18%..80%], [30%..92%] 구간을 8×8 로 리샘플
       (피해량 창 초상화는 아래쪽 ~30% 를 성급(★) 배지가 덮으므로 위쪽만 비교한다)
     · 아이템(40) + 조각(10): 192 bytes × 1 (48×48 아이콘 전체를 8×8 로 리샘플)
     → 총 ~70KB. APK 증가는 70KB 미만.
  2) `icon_templates_19_2.json` — 인덱스( id, kind, key, 한/영 이름, offset, 변형 수, 출처 URL,
     매칭 임계값 minScore/minMargin, bin 파일 크기·sha256 )

실행
  python3 scripts/build_icon_templates.py                 # 기본: ../app/src/main/assets 에 생성
  python3 scripts/build_icon_templates.py --offline       # 캐시된 HTML/아이콘만으로 재생성
  python3 scripts/build_icon_templates.py --cache-dir /tmp/tft_icons_cache
  python3 scripts/build_icon_templates.py --html-file saved.html

임계값(실스샷 4장으로 튜닝한 값 — README_KO.md 의 "v3 검증" 참고)
  · 챔피언: minScore 0.68, minMargin 0.07
      - 2048×945 실스샷 damage_left/damage_right 2장(초상화 23개)에서
        채택 11개 = 모두 정답 확인(눈으로 대조), 나머지 12개는 미달로 거부(오탐 0)
  · 아이템/조각: minScore 0.80, minMargin 0.05
      - 실스샷 item_bench 3장의 실제 아이템 10칸 전부 0.92~0.99 로 정답,
        소모품 칸(ItemRemover)은 0.57~0.59 → 임계값 아래로 자동 거부
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import sys
import time
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

DEFAULT_META_URL = "https://lolchess.gg/meta"
USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0 Safari/537.36"
)
NEXT_DATA_RE = re.compile(
    r"<script[^>]*\bid=[\"']__NEXT_DATA__[\"'][^>]*>(.*?)</script>", re.I | re.S
)

BASE_DIR = Path(__file__).resolve().parent
ASSETS_DIR = BASE_DIR.parent / "app" / "src" / "main" / "assets"
DEFAULT_CACHE_DIR = Path(os.environ.get("TFT_ICON_CACHE", str(Path.home() / ".cache" / "tft_icon_templates")))

# v3.6: 소모품(아이템 제거기 · 챔피언 복제기 · 재조합기 등) — 소지품 칸에서 완성 아이템과 구분한다.
# lolchess itemRefs 에는 일반/유물/상징/조각 외에 "소모품"(isNormal/isArtifact/isRadiant/isEmblem/isFromItem 이 모두 없는)
# 항목들이 따로 있고, 실기기 아이템 창에서 이 소모품들이 미인식(unknown)으로 남던 문제를 해결한다.
CONSUMABLE_KEYS = [
    "ChampionDuplicator",
    "ChampionDuplicator1",
    "LesserChampionDuplicator",
    "GoldenItemRemover",
    "ItemRemover",
    "Reforger",
    "ScissorSalvager",
    "LuckyItemChest",
    "RadiantLuckyItemChest",
    "MasterworkUpgrade",
]

# meta_comps_cache.json 의 components 별칭(영문 표시명) → lolchess itemRefs key
COMPONENT_KEY_MAP = {
    "B.F. Sword": "BFSword",
    "Tear of the Goddess": "TearOfTheGoddess",
    "Needlessly Large Rod": "NeedlesslyLargeRod",
    "Chain Vest": "ChainVest",
    "Negatron Cloak": "NegatronCloak",
    "Recurve Bow": "RecurveBow",
    "Giant's Belt": "GiantsBelt",
    "Sparring Gloves": "SparringGloves",
    "Spatula": "Spatula",
    "Frying Pan": "FryingPan",
}

FEATURE_SIZE = 8
# (start fraction, height fraction) — 순서 고정(index = variant index)
CHAMPION_VARIANTS = ((0.0, 0.62), (0.18, 0.62), (0.30, 0.62))
CHAMPION_MIN_SCORE = 0.68
CHAMPION_MIN_MARGIN = 0.07
ITEM_MIN_SCORE = 0.80
ITEM_MIN_MARGIN = 0.05

BIN_NAME = "icon_templates_19_2.bin"
INDEX_NAME = "icon_templates_19_2.json"


def _norm_key(text: str) -> str:
    return re.sub(r"[^0-9a-z가-힣]", "", (text or "").lower())


def fetch_text(url: str, timeout: float = 30.0) -> str:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Referer": "https://lolchess.gg/meta"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read().decode("utf-8", "ignore")


def fetch_bytes(url: str, timeout: float = 30.0) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Referer": "https://lolchess.gg/meta"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read()


def parse_next_data(html: str) -> dict:
    m = NEXT_DATA_RE.search(html)
    if not m:
        raise RuntimeError("__NEXT_DATA__ 스크립트를 찾지 못했습니다 (lolchess 페이지 구조 변경?)")
    return json.loads(m.group(1))


def extract_refs(next_data: dict):
    """__NEXT_DATA__ → (champions_by_key, items_by_key)."""
    queries = next_data["props"]["pageProps"]["dehydratedState"]["queries"]
    champions, items = None, None
    for q in queries:
        key = q.get("queryKey") or []
        data = (q.get("state") or {}).get("data") or {}
        head = str(key[0]) if key else ""
        if head == "championRefs" and isinstance(data, dict) and "champions" in data:
            champions = {c["key"]: c for c in data["champions"] if c.get("key")}
        elif head == "itemRefs" and isinstance(data, dict) and "items" in data:
            items = {i["key"]: i for i in data["items"] if i.get("key")}
    if not champions or not items:
        raise RuntimeError("championRefs / itemRefs 를 __NEXT_DATA__ 에서 찾지 못했습니다")
    return champions, items


def make_feature_jpeg_or_png(data: bytes, kind: str, variant_count: int):
    """아이콘 바이트 → 8×8 RGB 바이트(variant_count × 192)."""
    from io import BytesIO
    from PIL import Image

    im = Image.open(BytesIO(data)).convert("RGB")
    w, h = im.size
    out = bytearray()
    if kind == "champion":
        for start, frac in CHAMPION_VARIANTS[:variant_count]:
            box = (0.0, h * start, float(w), h * (start + frac))
            thumb = im.resize((FEATURE_SIZE, FEATURE_SIZE), Image.BILINEAR, box=box)
            out += thumb.tobytes()
    else:
        thumb = im.resize((FEATURE_SIZE, FEATURE_SIZE), Image.BILINEAR)
        out += thumb.tobytes()
    return bytes(out)


def build(meta_path: Path, cache_dir: Path, html_file: Path | None, offline: bool):
    meta = json.loads(meta_path.read_text(encoding="utf-8"))
    aliases = meta.get("aliases") or {}
    unit_keys = list((aliases.get("units") or {}).keys())
    item_keys = list((aliases.get("items") or {}).keys())
    comp_display = list((aliases.get("components") or {}).keys())

    cache_dir.mkdir(parents=True, exist_ok=True)
    html_path = cache_dir / "lolchess_meta.html"
    if html_file is not None:
        html = html_file.read_text(encoding="utf-8", errors="ignore")
    elif html_path.exists() and (offline or html_path.stat().st_size > 1000):
        html = html_path.read_text(encoding="utf-8", errors="ignore")
    else:
        if offline:
            raise RuntimeError(f"--offline 인데 캐시 HTML 이 없습니다: {html_path}")
        html = fetch_text(DEFAULT_META_URL)
        html_path.write_text(html, encoding="utf-8")

    champions_ref, items_ref = extract_refs(parse_next_data(html))
    print(f"[refs] champions={len(champions_ref)} items={len(items_ref)}")

    entries = []  # (kind, key, aliasKey, nameKo, nameEn, sourceUrl, imageBytes)
    missing = []

    def get_image(cache_name: str, url: str) -> bytes | None:
        p = cache_dir / cache_name
        if p.exists() and p.stat().st_size > 0:
            return p.read_bytes()
        if offline:
            return None
        try:
            data = fetch_bytes(url)
            p.write_bytes(data)
            return data
        except Exception as exc:  # noqa: BLE001
            print(f"[warn] 아이콘 다운로드 실패 {url}: {exc}")
            return None

    # 1) 챔피언
    for key in unit_keys:
        ref = champions_ref.get(key)
        if not ref:
            missing.append(("champion", key))
            continue
        url = ref.get("imageUrl") or ""
        if not url:
            missing.append(("champion", key))
            continue
        data = get_image(f"champ_{key}.img", url)
        if data is None:
            missing.append(("champion", key))
            continue
        name_ko = ref.get("name") or key
        entries.append(dict(kind="champion", key=key, alias_key=key, name_ko=name_ko, name_en=key, url=url, data=data))

    # 2) 완성 아이템
    for key in item_keys:
        ref = items_ref.get(key)
        if not ref or not ref.get("imageUrl"):
            missing.append(("item", key))
            continue
        url = ref["imageUrl"]
        data = get_image(f"item_{key}.img", url)
        if data is None:
            missing.append(("item", key))
            continue
        entries.append(dict(kind="item", key=key, alias_key=key, name_ko=ref.get("name") or key, name_en=key, url=url, data=data))

    # 3) 조각(components) — meta 별칭 이름 → lolchess 키
    for disp in comp_display:
        lkey = COMPONENT_KEY_MAP.get(disp)
        ref = items_ref.get(lkey) if lkey else None
        if ref is None:
            missing.append(("component", disp))
            continue
        url = ref.get("imageUrl") or ""
        if not url:
            missing.append(("component", disp))
            continue
        data = get_image(f"item_{lkey}.img", url)
        if data is None:
            missing.append(("component", disp))
            continue
        entries.append(dict(kind="component", key=lkey, alias_key=disp, name_ko=ref.get("name") or disp, name_en=disp, url=url, data=data))

    # 4) v3.6 소모품(아이템 제거기 · 챔피언 복제기 · 재조합기 · 상자 등)
    for lkey in CONSUMABLE_KEYS:
        ref = items_ref.get(lkey)
        if not ref or not ref.get("imageUrl"):
            missing.append(("consumable", lkey))
            continue
        url = ref["imageUrl"]
        data = get_image(f"item_{lkey}.img", url)
        if data is None:
            missing.append(("consumable", lkey))
            continue
        name_ko = ref.get("name") or lkey
        entries.append(dict(kind="consumable", key=lkey, alias_key=name_ko, name_ko=name_ko, name_en=lkey, url=url, data=data))

    # 템플릿 정렬: champion(키 알파벳) → item(키) → component(표시명) → consumable(표시명)
    order = {"champion": 0, "item": 1, "component": 2, "consumable": 3}
    entries.sort(key=lambda e: (order[e["kind"]], e["alias_key"]))

    blob = bytearray()
    templates = []
    for e in entries:
        variants = len(CHAMPION_VARIANTS) if e["kind"] == "champion" else 1
        feat = make_feature_jpeg_or_png(e["data"], e["kind"], variants)
        off = len(blob)
        blob += feat
        templates.append(
            {
                "id": f'{e["kind"]}:{e["alias_key"]}',
                "kind": e["kind"],
                "key": e["key"],
                "aliasKey": e["alias_key"],
                "nameKo": e["name_ko"],
                "nameEn": e["name_en"],
                "offset": off,
                "bytes": len(feat),
                "variants": variants,
                "sourceUrl": e["url"],
            }
        )

    bin_bytes = bytes(blob)
    sha = hashlib.sha256(bin_bytes).hexdigest()
    index = {
        "schema": 1,
        "set": meta.get("set"),
        "patch": meta.get("patch"),
        "generatedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "source": "https://lolchess.gg/meta __NEXT_DATA__ (championRefs.imageUrl / itemRefs.imageUrl)",
        "feature": {
            "size": FEATURE_SIZE,
            "bytesPerVariant": FEATURE_SIZE * FEATURE_SIZE * 3,
            "metric": "cosine(mean-centered RGB vector)",
            "championVariants": [{"start": a, "height": b} for a, b in CHAMPION_VARIANTS],
            "itemVariants": [{"start": 0.0, "height": 1.0}],
            "note": "champion: 피해량 창 초상화에서 성급(★) 배지가 덮지 않는 위쪽 구간만 비교; item: 아이콘 전체",
        },
        "thresholds": {
            "champion": {"minScore": CHAMPION_MIN_SCORE, "minMargin": CHAMPION_MIN_MARGIN},
            "item": {"minScore": ITEM_MIN_SCORE, "minMargin": ITEM_MIN_MARGIN},
        },
        "binFile": BIN_NAME,
        "binBytes": len(bin_bytes),
        "binSha256": sha,
        "counts": {
            "champion": sum(1 for t in templates if t["kind"] == "champion"),
            "item": sum(1 for t in templates if t["kind"] == "item"),
            "component": sum(1 for t in templates if t["kind"] == "component"),
            "consumable": sum(1 for t in templates if t["kind"] == "consumable"),
        },
        "templates": templates,
    }
    return index, bin_bytes, missing


def main() -> int:
    ap = argparse.ArgumentParser(description="TFT v3 아이콘 템플릿(8×8 RGB) 생성기")
    ap.add_argument("--meta", type=Path, default=ASSETS_DIR / "meta_comps_cache.json")
    ap.add_argument("--out-dir", type=Path, default=ASSETS_DIR)
    ap.add_argument("--cache-dir", type=Path, default=DEFAULT_CACHE_DIR)
    ap.add_argument("--html-file", type=Path, default=None)
    ap.add_argument("--offline", action="store_true")
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()

    index, bin_bytes, missing = build(args.meta, args.cache_dir, args.html_file, args.offline)
    c = index["counts"]
    print(
        f"[build] champion={c['champion']} item={c['item']} component={c['component']} consumable={c.get('consumable', 0)} "
        f"bin={index['binBytes']} bytes sha256={index['binSha256'][:16]}… missing={len(missing)}"
    )
    if missing:
        print("[missing]", missing)
    if args.dry_run:
        return 0

    args.out_dir.mkdir(parents=True, exist_ok=True)
    (args.out_dir / BIN_NAME).write_bytes(bin_bytes)
    (args.out_dir / INDEX_NAME).write_text(json.dumps(index, ensure_ascii=False, indent=1), encoding="utf-8")
    print(f"[ok] wrote {args.out_dir / BIN_NAME} and {args.out_dir / INDEX_NAME}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
