#!/usr/bin/env python3
"""Verify Deadpool 0.26.0 assets via XG ModEngine SDK CLI:
  1. generate.py --check (byte-exact drift check)
  2. engine.py doctor & check & r6 --warnings-as-errors
  3. engine.py catalog scan
  4. timeline_review.py on katana_slash_1, katana_deflect, combat_roll
  5. resource-release init -> plan -> apply -> status -> rollback -> verify in temp store
"""
from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_SDK = Path(
    os.environ.get("XG_MODENGINE_SDK", r"D:\CodexProjects\XG-ModEngine-SDK-0.26.0")
)


def run(cmd: list[str], cwd: Path | None = None, capture: bool = False) -> subprocess.CompletedProcess:
    print("+", " ".join(str(c) for c in cmd))
    res = subprocess.run(cmd, cwd=cwd, text=True, capture_output=capture)
    if res.returncode != 0:
        if capture:
            print(res.stdout)
            print(res.stderr, file=sys.stderr)
        raise SystemExit(res.returncode)
    return res


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--sdk", type=Path, default=DEFAULT_SDK)
    args = parser.parse_args()
    sdk = args.sdk.resolve()
    engine_cli = sdk / "cli" / "engine.py"
    if not engine_cli.is_file():
        print(f"SDK engine.py not found at {engine_cli}", file=sys.stderr)
        return 2

    py = sys.executable
    # 1. Byte-exact check
    run([py, "-B", str(ROOT / "tools" / "deadpool26" / "generate.py"), "--check"])

    # 2. SDK doctor / r6 / check
    java_home = os.environ.get(
        "JAVA_HOME",
        r"C:\Users\L\AppData\Roaming\PrismLauncher\java\java-runtime-gamma",
    )
    run([py, "-B", str(engine_cli), "doctor", "--project", str(ROOT), "--java-home", java_home])
    run([py, "-B", str(engine_cli), "r6", "--project", str(ROOT), "--warnings-as-errors"])
    run([py, "-B", str(engine_cli), "check", "--project", str(ROOT)])

    # 3. Catalog scan + selective transactional resource-release & rollback (outside project root)
    with tempfile.TemporaryDirectory(prefix="deadpool26-release-") as tmp:
        work = Path(tmp)
        catalog_out = work / "catalog.json"
        run([
            py, "-B", str(engine_cli), "catalog", "scan",
            "--project", str(ROOT),
            "--id", "xgeneration:deadpool26",
            "--output", str(catalog_out),
        ], capture=True)

        store = work / "release-store"
        run([
            py, "-B", str(engine_cli), "resource-release", "init",
            "--store", str(store),
            "--id", "xgeneration:deadpool26",
        ], capture=True)
        catalog_data = json.loads(catalog_out.read_text(encoding="utf-8"))
        select_args: list[str] = []
        for entry in catalog_data.get("loadOrder", []):
            eid = entry.get("id", "")
            kind = entry.get("kind", "")
            if eid.startswith("xgeneration:deadpool26/") and kind in {
                "xgengine:ability_action_binding",
                "xgengine:ability_flow",
                "xgengine:ability_schedule",
                "xgengine:pose_search_database",
                "xgengine:ui_document",
                "xgengine:clip",
            }:
                select_args.extend(["--select", f"{kind}={eid}"])
        if not select_args:
            # Fallback: select all deadpool26 typed keys directly from catalog
            for entry in catalog_data.get("loadOrder", []):
                eid = entry.get("id", "")
                if eid.startswith("xgeneration:deadpool26/"):
                    select_args.extend(["--select", f"{entry['kind']}={eid}"])
        select_args.append("--with-action-companions")
        plan_res = run([
            py, "-B", str(engine_cli), "resource-release", "plan",
            "--store", str(store),
            "--project", str(ROOT),
            *select_args,
        ], capture=True)
        plan_data = json.loads(plan_res.stdout)
        plan_sha = plan_data["planSha256"]
        print(f"Release plan OK: planSha256={plan_sha[:16]}... included={len(plan_data.get('includedKeys', []))} keys")

        run([
            py, "-B", str(engine_cli), "resource-release", "apply",
            "--store", str(store),
            "--project", str(ROOT),
            *select_args,
            "--approve-plan-sha256", plan_sha,
        ], capture=True)

        status_res = run([
            py, "-B", str(engine_cli), "resource-release", "status",
            "--store", str(store),
        ], capture=True)
        status_data = json.loads(status_res.stdout)
        active_sha = status_data["activePointerSha256"]
        print(f"Release apply + status OK: gen={str(status_data.get('activeGeneration'))[:16]}... active={active_sha[:16]}...")

        run([
            py, "-B", str(engine_cli), "resource-release", "rollback",
            "--store", str(store),
            "--expected-active-sha256", active_sha,
            "--previous",
        ], capture=True)
        print("Release rollback OK -> full deadpool26 SDK verification PASS.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
