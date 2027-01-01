#!/usr/bin/env python3
"""将琴·葛蕾实机 QA 录制的 PNG 序列帧合成为高清 MP4 视频并导出关键审查截图。"""

from __future__ import annotations

import json
import shutil
import subprocess
import sys
from pathlib import Path

import imageio_ffmpeg
from PIL import Image


def main() -> int:
    if len(sys.argv) < 2:
        print("用法: python tools/encode_jean_grey_video.py <qa_output_dir> [run_saves_dir]")
        return 2

    out_dir = Path(sys.argv[1]).resolve()
    frames_dir = out_dir / "frames"
    video_path = out_dir / "jean_grey_telekinesis_qa.mp4"
    report_path = out_dir / "qa_report.json"

    frames = sorted(frames_dir.glob("frame_*.png"))
    if not frames:
        print(f"错误：未找到序列帧 ({frames_dir})")
        return 1

    ffmpeg_exe = imageio_ffmpeg.get_ffmpeg_exe()
    cmd = [
        ffmpeg_exe,
        "-y",
        "-framerate",
        "20",
        "-i",
        str(frames_dir / "frame_%04d.png"),
        "-c:v",
        "libx264",
        "-pix_fmt",
        "yuv420p",
        "-crf",
        "20",
        "-movflags",
        "+faststart",
        str(video_path),
    ]
    res = subprocess.run(cmd, capture_output=True, text=True)
    if res.returncode != 0:
        print(res.stderr)
        return res.returncode

    # 提取 6 张关键节点截图并拼成一张 3x2 概览图便于人工与自动核验画面质量。
    key_indices = {
        "01_floating_shards_cyan_outline": 58,
        "02_single_shot_action_and_hit": 82,
        "03_tp_barrage_4_shards_at_mob": 177,
        "04_fp_barrage_4_shards_at_sky": 264,
        "05_entity_control_cyan_ring": 318,
        "06_entity_launch_action": 333,
    }
    shots_dir = out_dir / "keyframes"
    shots_dir.mkdir(parents=True, exist_ok=True)
    tiles: list[Image.Image] = []
    for name, idx in key_indices.items():
        safe_idx = min(max(idx, 0), len(frames) - 1)
        src = frames[safe_idx]
        dst = shots_dir / f"{name}.png"
        shutil.copy2(src, dst)
        with Image.open(src) as img:
            tiles.append(img.convert("RGB").resize((640, 360)))

    sheet = Image.new("RGB", (640 * 3, 360 * 2))
    for i, tile in enumerate(tiles):
        sheet.paste(tile, ((i % 3) * 640, (i // 3) * 360))
    sheet_path = out_dir / "qa_contact_sheet.png"
    sheet.save(sheet_path)

    # 如提供 run/saves 目录，则仅清理本次报告里记录的临时 JeanGreyQA-* 存档，绝不碰用户旧档。
    if len(sys.argv) >= 3 and report_path.is_file():
        saves_dir = Path(sys.argv[2]).resolve()
        report = json.loads(report_path.read_text(encoding="utf-8"))
        world_name = report.get("worldName", "")
        if world_name.startswith("JeanGreyQA-"):
            target_save = saves_dir / world_name
            if target_save.is_dir():
                shutil.rmtree(target_save, ignore_errors=True)
                print(f"已清理本次临时测试存档: {target_save}")

    size_mb = video_path.stat().st_size / (1024 * 1024)
    print(f"视频合成完成: {video_path} ({len(frames)} 帧, {size_mb:.2f} MB)")
    print(f"关键帧拼图: {sheet_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
