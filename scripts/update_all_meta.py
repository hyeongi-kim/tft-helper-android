#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""TFT 메타 자동 갱신 (GitHub Actions 매일 실행 + 로컬 수동 실행 공용).

하는 일
  1) scripts/fetch_meta.py 를 실행해 https://lolchess.gg/meta →
     app/src/main/assets/meta_comps_cache.json 갱신
     - fetch_meta.py 는 검증을 통과한 경우에만 임시 파일 → os.replace() 로 원자적 교체하며,
       네트워크 오류·차단·구조 변경·빈 결과면 기존 캐시 파일을 건드리지 않는다.
     - 이 스크립트도 실행 전 캐시 스냅샷을 들고 있다가, 실행 결과를 한 번 더 검증해
       문제가 있으면 스냅샷 그대로 되돌린다(이중 안전장치).
  2) app/src/main/assets/meta_sync_status.json 작성
     - updated_at / patch / comp_count / 상태 설명 + 외부 통계 파일 보존 여부 기록
  3) external_comp_stats.json 은 절대 수정하지 않는다.
     - 이 파일은 MetaTFT / TFTCodex 19.2b 공개 통계의 수기 요약(자동 수집 소스 없음)이라
       이번 실행에서 "보존(preserved)" 되었음을 상태 파일에 명확히 적는다.
     - (나중에 자동 수집 스크립트가 생기면 STATUS_REFRESHED 로 바꿔 기록하면 된다.)

종료 코드: 0 성공 / 2 네트워크·HTTP 오류 / 3 파싱·구조 실패 / 1 그 외
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import tempfile
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Mapping, Optional

SCRIPT_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPT_DIR.parent
DEFAULT_ASSETS_DIR = REPO_ROOT / "app" / "src" / "main" / "assets"

CACHE_FILENAME = "meta_comps_cache.json"
STATUS_FILENAME = "meta_sync_status.json"
EXTERNAL_STATS_FILENAME = "external_comp_stats.json"

STATUS_SUCCESS = "success"
STATUS_FAILED = "failed"
STATUS_PRESERVED = "preserved"
STATUS_REFRESHED = "refreshed"
STATUS_MISSING = "missing"


def _iso_utc_now() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def _write_json_atomic(doc: Mapping[str, Any], target: Path) -> None:
    target.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=target.name + ".", suffix=".tmp", dir=str(target.parent))
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            json.dump(doc, handle, ensure_ascii=False, indent=2)
            handle.write("\n")
        try:
            os.chmod(tmp_name, 0o644)
        except OSError:
            pass
        os.replace(tmp_name, target)
    except BaseException:
        try:
            os.unlink(tmp_name)
        except OSError:
            pass
        raise


def _write_bytes_atomic(data: bytes, target: Path) -> None:
    target.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=target.name + ".", suffix=".tmp", dir=str(target.parent))
    try:
        with os.fdopen(fd, "wb") as handle:
            handle.write(data)
        try:
            os.chmod(tmp_name, 0o644)
        except OSError:
            pass
        os.replace(tmp_name, target)
    except BaseException:
        try:
            os.unlink(tmp_name)
        except OSError:
            pass
        raise


def _load_json(path: Path) -> Optional[dict[str, Any]]:
    try:
        with path.open("r", encoding="utf-8") as handle:
            doc = json.load(handle)
    except (OSError, json.JSONDecodeError, UnicodeDecodeError):
        return None
    return doc if isinstance(doc, dict) else None


def _validate_meta_cache(doc: Any) -> tuple[bool, str]:
    """meta_comps_cache.json 이 매처에서 쓸 수 있는 형태인지 가볍게 재검증한다."""
    if not isinstance(doc, dict):
        return False, "최상위가 JSON 객체가 아닙니다"
    comps = doc.get("comps")
    if not isinstance(comps, list) or not comps:
        return False, "comps 목록이 없거나 비어 있습니다"
    seen_ids: set[str] = set()
    for i, comp in enumerate(comps):
        if not isinstance(comp, dict):
            return False, f"comps[{i}]가 JSON 객체가 아닙니다"
        cid = comp.get("id")
        if not isinstance(cid, str) or not cid.strip():
            return False, f"comps[{i}]의 id가 비어 있습니다"
        if cid in seen_ids:
            return False, f"중복된 comp id: {cid}"
        seen_ids.add(cid)
        for list_key in ("core_units", "all_units", "core_items"):
            value = comp.get(list_key)
            if not isinstance(value, list) or any(not isinstance(v, str) or not v.strip() for v in value):
                return False, f"comps[{i}]({cid})의 {list_key}가 문자열 목록이 아닙니다"
        if not comp["core_units"] or not comp["all_units"]:
            return False, f"comps[{i}]({cid})의 core_units/all_units가 비어 있습니다"
        if any(u not in comp["all_units"] for u in comp["core_units"]):
            return False, f"comps[{i}]({cid})의 core_units가 all_units에 없습니다"
    return True, f"덱 {len(comps)}개"


def _external_stats_summary(stats_path: Path, meta_patch: Optional[str]) -> dict[str, Any]:
    """external_comp_stats.json 은 읽기만 하고 절대 수정하지 않는다."""
    stats = _load_json(stats_path)
    if stats is None:
        return {
            "file": EXTERNAL_STATS_FILENAME,
            "status": STATUS_MISSING,
            "preserved": False,
            "refreshed": False,
            "patch": None,
            "retrieved": None,
            "entry_count": 0,
            "note_ko": (
                "external_comp_stats.json 이 없어 외부 통계(겹침 시 평균 순위 등)는 이번 실행에서 갱신되지 않았습니다. "
                "이 스크립트는 외부 통계를 자동 수집하지 않습니다."
            ),
        }

    entries = stats.get("entries")
    entry_count = len(entries) if isinstance(entries, list) else 0
    stats_patch = stats.get("patch")
    retrieved = stats.get("retrieved")
    patch_matches = bool(stats_patch and meta_patch and str(stats_patch) == str(meta_patch))
    if patch_matches:
        patch_note = f"메타 캐시와 같은 패치({stats_patch}) 기준입니다."
    else:
        patch_note = (
            f"외부 통계는 패치 {stats_patch} 기준으로 남아 있어, 메타 캐시(패치 {meta_patch})와 패치가 다를 수 있습니다. "
            "참고 지표로만 사용하세요."
        )
    return {
        "file": EXTERNAL_STATS_FILENAME,
        "status": STATUS_PRESERVED,
        "preserved": True,
        "refreshed": False,
        "patch": stats_patch,
        "retrieved": retrieved,
        "entry_count": entry_count,
        "patch_matches_meta": patch_matches,
        "note_ko": (
            "외부 통계(MetaTFT/TFTCodex 수기 요약)는 자동 수집 소스가 없어 이번 실행에서도 기존 파일을 "
            f"그대로 보존했습니다. {patch_note}"
        ),
    }


def _cached_meta_summary(cache_path: Path) -> tuple[Optional[str], Optional[int], Optional[int], Optional[str]]:
    """캐시 파일에서 (patch, set, comp_count, fetched_at) 만 읽는다."""
    doc = _load_json(cache_path)
    if doc is None:
        return None, None, None, None
    comps = doc.get("comps")
    comp_count = len(comps) if isinstance(comps, list) else None
    patch = doc.get("patch")
    set_number = doc.get("set") if isinstance(doc.get("set"), int) else None
    fetched_at = doc.get("fetched_at")
    return (str(patch) if patch is not None else None,
            set_number,
            comp_count,
            str(fetched_at) if fetched_at is not None else None)


def _previous_success_at(status_path: Path, cache_fetched_at: Optional[str]) -> Optional[str]:
    if cache_fetched_at:
        return cache_fetched_at
    prev = _load_json(status_path)
    if prev and isinstance(prev.get("updated_at"), str):
        return prev["updated_at"]
    return None


def _run_fetch(
    fetch_script: Path,
    *,
    output_path: Path,
    source: Optional[str],
    timeout: float,
    min_comps: int,
) -> subprocess.CompletedProcess[str]:
    cmd = [
        sys.executable,
        str(fetch_script),
        "--output",
        str(output_path),
        "--timeout",
        str(timeout),
        "--min-comps",
        str(min_comps),
    ]
    if source:
        cmd.extend(["--source", source])
    return subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")


def main(argv: Optional[list[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="롤체지지 /meta → meta_comps_cache.json 갱신 + meta_sync_status.json 기록"
    )
    parser.add_argument("--assets-dir", metavar="DIR", default=str(DEFAULT_ASSETS_DIR),
                        help="assets 폴더 (기본: app/src/main/assets)")
    parser.add_argument("--source", metavar="URL", default=None,
                        help="fetch_meta.py 에 넘길 수집 URL (기본: https://lolchess.gg/meta)")
    parser.add_argument("--timeout", type=float, default=20.0, metavar="SEC", help="HTTP 타임아웃(초, 기본 20)")
    parser.add_argument("--min-comps", type=int, default=1, metavar="N", help="허용 최소 덱 수(기본 1)")
    parser.add_argument("--dry-run", action="store_true", help="fetched 결과를 파일에 쓰지 않고 상태만 출력")
    args = parser.parse_args(argv)

    assets_dir = Path(args.assets_dir).resolve()
    cache_path = assets_dir / CACHE_FILENAME
    status_path = assets_dir / STATUS_FILENAME
    stats_path = assets_dir / EXTERNAL_STATS_FILENAME
    fetch_script = SCRIPT_DIR / "fetch_meta.py"

    if not fetch_script.exists():
        print(f"[오류] fetch_meta.py 를 찾을 수 없습니다: {fetch_script}", file=sys.stderr)
        return 1

    snapshot_bytes: Optional[bytes] = None
    if cache_path.exists():
        try:
            snapshot_bytes = cache_path.read_bytes()
        except OSError:
            snapshot_bytes = None

    print(f"[1/2] 메타 수집: {fetch_script} → {cache_path}")
    result = _run_fetch(
        fetch_script,
        output_path=cache_path,
        source=args.source,
        timeout=args.timeout,
        min_comps=args.min_comps,
    )
    if result.stdout:
        print(result.stdout.rstrip())
    if result.stderr:
        print(result.stderr.rstrip(), file=sys.stderr)

    checked_at = _iso_utc_now()
    new_doc: Optional[dict[str, Any]] = None
    validate_msg = ""
    if result.returncode == 0:
        new_doc = _load_json(cache_path)
        ok, validate_msg = _validate_meta_cache(new_doc)
        if not ok:
            new_doc = None

    success = result.returncode == 0 and new_doc is not None

    if not success:
        # fetch_meta.py 는 실패 시 파일을 건드리지 않지만, 혹시 바뀌었거나 깨졌으면 스냅샷으로 되돌린다.
        reason = f"fetch_meta.py 종료 코드 {result.returncode}"
        if result.returncode == 0 and new_doc is None:
            reason = f"생성된 캐시 검증 실패: {validate_msg}"
        restored = False
        if snapshot_bytes is not None:
            try:
                current = cache_path.read_bytes() if cache_path.exists() else None
            except OSError:
                current = None
            if current != snapshot_bytes:
                _write_bytes_atomic(snapshot_bytes, cache_path)
                restored = True
        patch, set_number, comp_count, fetched_at = _cached_meta_summary(cache_path)
        updated_at = _previous_success_at(status_path, fetched_at) or checked_at
        status_doc: dict[str, Any] = {
            "schema_version": 1,
            "status": STATUS_FAILED,
            "checked_at": checked_at,
            "updated_at": updated_at,
            "patch": patch,
            "set": set_number,
            "comp_count": comp_count,
            "cache_file": CACHE_FILENAME,
            "cache_fetched_at": fetched_at,
            "cache_changed": False,
            "cache_preserved": True,
            "error": reason,
            "status_ko": (
                "이번 자동 수집은 실패했습니다(" + reason + "). "
                "검증된 기존 meta_comps_cache.json 은 그대로 보존했습니다"
                + (" (실행 중 변경된 내용은 스냅샷으로 되돌림)" if restored else "")
                + "."
            ),
            "external_stats": _external_stats_summary(stats_path, patch),
        }

        if not args.dry_run:
            _write_json_atomic(status_doc, status_path)
            print(f"[2/2] 실패 상태 기록: {status_path}")
        else:
            print(json.dumps(status_doc, ensure_ascii=False, indent=2))
        print(f"[실패] {reason} — 기존 캐시를 보존했습니다: {cache_path}", file=sys.stderr)
        return result.returncode if result.returncode not in (0, None) else 3

    # ---- 성공 ----
    assert new_doc is not None
    comps = new_doc.get("comps") or []
    patch = new_doc.get("patch")
    set_number = new_doc.get("set")
    fetched_at = new_doc.get("fetched_at")
    try:
        new_bytes = cache_path.read_bytes()
    except OSError:
        new_bytes = None
    cache_changed = snapshot_bytes is None or new_bytes != snapshot_bytes

    # 재검증 실패 시 되돌리는 이중 안전장치는 위에서 이미 처리했고, 여기 도달하면 검증 통과 상태다.
    external = _external_stats_summary(stats_path, patch)
    status_doc = {
        "schema_version": 1,
        "status": STATUS_SUCCESS,
        "checked_at": checked_at,
        "updated_at": fetched_at or checked_at,
        "patch": patch,
        "set": set_number,
        "comp_count": len(comps),
        "cache_file": CACHE_FILENAME,
        "cache_fetched_at": fetched_at,
        "source_url": new_doc.get("source_url"),
        "cache_changed": cache_changed,
        "cache_preserved": False,
        "status_ko": (
            f"롤체지지 /meta 에서 메타 덱 {len(comps)}개를 갱신했습니다(패치 {patch} · 세트 {set_number}). "
            "외부 통계(external_comp_stats.json)는 자동 수집 소스가 없어 기존 파일을 그대로 보존했습니다."
        ),
        "external_stats": external,
    }

    print(f"[2/2] 상태 기록: {status_path}")
    if args.dry_run:
        print(json.dumps(status_doc, ensure_ascii=False, indent=2))
        return 0

    _write_json_atomic(status_doc, status_path)
    print(
        f"[완료] 패치 {patch} · 덱 {len(comps)}개 · 캐시 변경 {'있음' if cache_changed else '없음'} · "
        f"외부 통계 {external['status']}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
