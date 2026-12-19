"""Generate reproducible synthetic evaluation dataset for the model evaluation center.

Produces:
  - one raw-feature CSV per participant (for train_hybrid_shadow.py)
  - one JSONL held-out evaluation set (for the JVM evaluation runner)
  - dataset manifest with version/source/seed

The data is synthetic and explicitly labelled as such; it never claims to be real-device data.
"""

from __future__ import annotations

import argparse
import json
import math
import random
from pathlib import Path

LABELS = ["normal", "head_down", "distracted_left", "distracted_right", "drowsy", "away"]
FEATURE_COLUMNS = [
    "raw_pitch", "raw_yaw", "face_scale", "face_cx", "face_cy",
    "eye_open", "mouth_open", "smile",
    "ear_x", "ear_y", "ear_z",
    "sh_x", "sh_y", "sh_z",
    "axis_x", "axis_y", "axis_z",
    "lum_face", "lum_frame",
]
CSV_COLUMNS = ["round", "ts_s", "label", *FEATURE_COLUMNS]


def _base(participant_index: int) -> dict[str, float]:
    offset = participant_index * 0.7
    return {
        "raw_pitch": -10.0 + offset * 0.1,
        "raw_yaw": 0.0,
        "face_scale": 0.200 + offset * 0.002,
        "face_cx": 0.50,
        "face_cy": 0.42,
        "eye_open": 0.80,
        "mouth_open": 0.08,
        "smile": 0.20,
        "ear_x": 0.40, "ear_y": 0.35, "ear_z": 0.10,
        "sh_x": 0.50, "sh_y": 0.62, "sh_z": 0.05,
        "axis_x": 1.00, "axis_y": 0.00, "axis_z": 0.00,
        "lum_face": 0.52, "lum_frame": 0.46,
    }


def _sample_for(label: str, rng: random.Random, participant_index: int) -> dict[str, float]:
    row = _base(participant_index)
    jitter = lambda a, b: rng.uniform(a, b)
    if label == "normal":
        row.update(raw_pitch=-9 + jitter(-4, 4), raw_yaw=jitter(-6, 6),
                   eye_open=jitter(0.65, 0.92), smile=jitter(0.1, 0.35))
    elif label == "head_down":
        row.update(raw_pitch=jitter(28, 42), raw_yaw=jitter(-8, 8), face_scale=0.215,
                   eye_open=jitter(0.45, 0.75), face_cy=0.50)
    elif label == "distracted_left":
        row.update(raw_yaw=jitter(32, 46), raw_pitch=jitter(-6, 6), face_cx=0.62)
    elif label == "distracted_right":
        row.update(raw_yaw=jitter(-46, -32), raw_pitch=jitter(-6, 6), face_cx=0.38)
    elif label == "drowsy":
        row.update(eye_open=jitter(0.08, 0.24), mouth_open=jitter(0.25, 0.45),
                   raw_pitch=jitter(2, 16), smile=jitter(0.0, 0.08))
    elif label == "away":
        row.update(face_scale=jitter(0.02, 0.07), face_cx=jitter(0.90, 1.0),
                   raw_pitch=0.0, raw_yaw=0.0, eye_open=0.0, lum_face=0.30)
    return {k: round(v, 4) for k, v in row.items()}


def generate_participant(participant: str, index: int, rounds: int, seed: int) -> list[dict]:
    rng = random.Random(seed)
    rows: list[dict] = []
    ts = 0.0
    for round_index in range(1, rounds + 1):
        for _ in range(10):
            cal = _base(index)
            cal.update(raw_pitch=-10.0 + rng.uniform(-0.8, 0.8), raw_yaw=rng.uniform(-1.0, 1.0))
            rows.append({"round": round_index, "ts_s": round(ts, 2), "label": "calibration",
                         **{k: round(v, 4) for k, v in cal.items()}})
            ts += 0.1
        order = LABELS[:]
        rng.shuffle(order)
        for label in order:
            for _ in range(40):
                rows.append({"round": round_index, "ts_s": round(ts, 2), "label": label,
                             **_sample_for(label, rng, index)})
                ts += 0.1
    return rows


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out-dir", default="docs/评测/datasets")
    parser.add_argument("--seed", type=int, default=20261219)
    parser.add_argument("--dataset-version", default="v1")
    args = parser.parse_args()

    out = Path(args.out_dir)
    raw_dir = out / "raw"
    eval_dir = out / "eval"
    raw_dir.mkdir(parents=True, exist_ok=True)
    eval_dir.mkdir(parents=True, exist_ok=True)

    participants = {"trainA": 0, "trainB": 1, "evalC": 2}
    for name, index in participants.items():
        rows = generate_participant(name, index, rounds=3, seed=args.seed + index)
        csv_path = raw_dir / f"{name}.csv"
        with csv_path.open("w", encoding="utf-8", newline="") as handle:
            handle.write(",".join(CSV_COLUMNS) + "\n")
            for row in rows:
                handle.write(",".join(str(row[c]) for c in CSV_COLUMNS) + "\n")

        if name.startswith("eval"):
            # JSONL for the JVM runner: drop calibration rows, compute relative angles per round.
            by_round: dict[int, list[dict]] = {}
            for row in rows:
                by_round.setdefault(int(row["round"]), []).append(row)
            jsonl = eval_dir / f"{name}.jsonl"
            with jsonl.open("w", encoding="utf-8") as handle:
                for round_rows in by_round.values():
                    cal = [r for r in round_rows if r["label"] == "calibration"]
                    pitch0 = sorted(r["raw_pitch"] for r in cal)[len(cal) // 2]
                    yaw0 = sorted(r["raw_yaw"] for r in cal)[len(cal) // 2]
                    scale0 = sorted(r["face_scale"] for r in cal)[len(cal) // 2]
                    for r in round_rows:
                        if r["label"] == "calibration":
                            continue
                        sample = {
                            "participant": name,
                            "round": r["round"],
                            "tsMs": int(round(r["ts_s"] * 1000)),
                            "truth": r["label"],
                            "relPitch": round(r["raw_pitch"] - pitch0, 4),
                            "relYaw": round(r["raw_yaw"] - yaw0, 4),
                            "scaleRatio": round(r["face_scale"] / scale0, 4),
                            "faceCx": r["face_cx"], "faceCy": r["face_cy"],
                            "eyeOpen": r["eye_open"], "mouthOpen": r["mouth_open"],
                            "smile": r["smile"],
                            "earX": r["ear_x"], "earY": r["ear_y"], "earZ": r["ear_z"],
                            "shX": r["sh_x"], "shY": r["sh_y"], "shZ": r["sh_z"],
                            "axisX": r["axis_x"], "axisY": r["axis_y"], "axisZ": r["axis_z"],
                            "lumFace": r["lum_face"], "lumFrame": r["lum_frame"],
                        }
                        handle.write(json.dumps(sample, ensure_ascii=False) + "\n")

    manifest = {
        "datasetVersion": args.dataset_version,
        "sourceType": "synthetic",
        "generator": "tools/gen_eval_dataset.py",
        "seed": args.seed,
        "trainParticipants": ["trainA", "trainB"],
        "evalParticipants": ["evalC"],
        "labelSpace": LABELS,
        "note": "可复现构造样本，不是真机数据；仅用于评测工具基线与回归对比",
    }
    (eval_dir / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"dataset written: {out} (train=trainA,trainB; eval=evalC)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())