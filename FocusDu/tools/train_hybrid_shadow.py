"""Train the six-class hybrid shadow model and export a portable tree ensemble.

The exported JSON contains the scaler, baseline logits and every tree node so the
same model can be evaluated by the Android shadow runner without LiteRT.
"""

from __future__ import annotations

import argparse
import json
import math
from datetime import datetime, timezone
from pathlib import Path

import numpy as np
import pandas as pd
from sklearn.ensemble import HistGradientBoostingClassifier
from sklearn.metrics import classification_report, f1_score
from sklearn.preprocessing import StandardScaler


LABELS = [
    "normal",
    "head_down",
    "distracted_left",
    "distracted_right",
    "drowsy",
    "away",
]

RAW_FEATURES = [
    "rel_pitch",
    "rel_yaw",
    "scale_ratio",
    "face_cx",
    "face_cy",
    "eye_open",
    "mouth_open",
    "smile",
    "ear_x",
    "ear_y",
    "ear_z",
    "sh_x",
    "sh_y",
    "sh_z",
    "axis_x",
    "axis_y",
    "axis_z",
    "lum_face",
    "lum_frame",
]

CSV_REQUIRED = {
    "round",
    "ts_s",
    "label",
    "raw_pitch",
    "raw_yaw",
    "face_scale",
    *[feature for feature in RAW_FEATURES if feature not in {"rel_pitch", "rel_yaw", "scale_ratio"}],
}

WINDOW_STATS = ["current", "mean", "std", "delta"]
MODEL_FEATURES = [
    f"{stat}:{feature}"
    for stat in WINDOW_STATS
    for feature in RAW_FEATURES
]


def parse_sample(value: str) -> tuple[str, Path]:
    if "=" not in value:
        raise argparse.ArgumentTypeError("sample must use PARTICIPANT=PATH")
    participant, path = value.split("=", 1)
    participant = participant.strip()
    if not participant:
        raise argparse.ArgumentTypeError("participant id cannot be empty")
    return participant, Path(path).expanduser()


def load_recording(participant: str, path: Path) -> pd.DataFrame:
    raw = pd.read_csv(path)
    missing = sorted(CSV_REQUIRED - set(raw.columns))
    if missing:
        raise ValueError(f"{path.name} missing columns: {missing}")

    raw = raw.copy()
    raw["participant"] = participant
    raw["source"] = path.name
    raw["group"] = raw["round"].astype(str) + "@" + raw["source"]
    raw["rel_pitch"] = 0.0
    raw["rel_yaw"] = 0.0
    raw["scale_ratio"] = 1.0
    for _, rows in raw.groupby("group"):
        calibration = rows[rows["label"] == "calibration"]
        if calibration.empty:
            continue
        pitch0 = float(calibration["raw_pitch"].median())
        yaw0 = float(calibration["raw_yaw"].median())
        scale0 = float(calibration["face_scale"].median())
        idx = rows.index
        raw.loc[idx, "rel_pitch"] = raw.loc[idx, "raw_pitch"] - pitch0
        raw.loc[idx, "rel_yaw"] = raw.loc[idx, "raw_yaw"] - yaw0
        raw.loc[idx, "scale_ratio"] = (
            raw.loc[idx, "face_scale"] / scale0 if scale0 > 1e-8 else 1.0
        )
    return raw[raw["label"].isin(LABELS)].reset_index(drop=True)


def window_features(
    recording: pd.DataFrame,
    window_sec: float,
    stride_sec: float,
    min_window_sec: float,
) -> tuple[np.ndarray, np.ndarray, np.ndarray, np.ndarray]:
    timestamps = recording["ts_s"].to_numpy(dtype=float)
    values = recording[RAW_FEATURES].to_numpy(dtype=float)
    labels = recording["label"].to_numpy()
    participants = recording["participant"].to_numpy()
    rows: list[np.ndarray] = []
    out_labels: list[str] = []
    out_participants: list[str] = []
    out_times: list[float] = []
    next_sample_time = timestamps[0] + min_window_sec

    for index, timestamp in enumerate(timestamps):
        if timestamp + 1e-9 < next_sample_time:
            continue
        start = int(np.searchsorted(timestamps, timestamp - window_sec, side="left"))
        window = values[start : index + 1]
        if len(window) < 2 or timestamp - timestamps[start] + 1e-9 < min_window_sec:
            continue
        current = window[-1]
        mean = window.mean(axis=0)
        std = window.std(axis=0)
        delta = window[-1] - window[0]
        rows.append(np.concatenate([current, mean, std, delta]))
        out_labels.append(labels[index])
        out_participants.append(participants[index])
        out_times.append(timestamp)
        next_sample_time += stride_sec

    if not rows:
        return (
            np.empty((0, len(MODEL_FEATURES)), dtype=float),
            np.empty(0, dtype=object),
            np.empty(0, dtype=object),
            np.empty(0, dtype=float),
        )
    return (
        np.vstack(rows),
        np.asarray(out_labels),
        np.asarray(out_participants),
        np.asarray(out_times, dtype=float),
    )


def tree_to_json(class_index: int, predictor) -> dict:
    nodes = predictor.nodes
    serialized = []
    for node in nodes:
        serialized.append(
            {
                "leaf": bool(node["is_leaf"]),
                "value": float(node["value"]),
                "feature": int(node["feature_idx"]),
                "threshold": float(node["num_threshold"]),
                "left": int(node["left"]),
                "right": int(node["right"]),
                "missingLeft": bool(node["missing_go_to_left"]),
            }
        )
    return {"classIndex": class_index, "nodes": serialized}


def predict_from_json(model: dict, windows: np.ndarray) -> np.ndarray:
    classes = model["classes"]
    mean = np.asarray(model["scaler"]["mean"], dtype=float)
    scale = np.asarray(model["scaler"]["scale"], dtype=float)
    scaled = (windows - mean) / scale
    logits = np.broadcast_to(
        np.asarray(model["baseline"], dtype=float),
        (len(windows), len(classes)),
    ).copy()
    for tree in model["trees"]:
        class_index = int(tree["classIndex"])
        nodes = tree["nodes"]
        for row_index, row in enumerate(scaled):
            node_index = 0
            while True:
                node = nodes[node_index]
                if node["leaf"]:
                    logits[row_index, class_index] += node["value"]
                    break
                value = row[node["feature"]]
                if math.isnan(value):
                    node_index = node["left"] if node["missingLeft"] else node["right"]
                elif value <= node["threshold"]:
                    node_index = node["left"]
                else:
                    node_index = node["right"]
    logits -= logits.max(axis=1, keepdims=True)
    exp = np.exp(logits)
    return exp / exp.sum(axis=1, keepdims=True)


def export_model(
    out_path: Path,
    scaler: StandardScaler,
    model: HistGradientBoostingClassifier,
    metadata: dict,
) -> dict:
    baseline = np.asarray(model._baseline_prediction, dtype=float).reshape(-1)
    if baseline.size == 1 and len(model.classes_) > 2:
        baseline = np.repeat(baseline, len(model.classes_))
    trees = []
    for iteration in model._predictors:
        for class_index, predictor in enumerate(iteration):
            trees.append(tree_to_json(class_index, predictor))

    payload = {
        "schemaVersion": 1,
        "modelType": "sklearn_hist_gradient_boosting",
        "status": metadata["status"],
        "classes": [str(c) for c in model.classes_],
        "rawFeatures": RAW_FEATURES,
        "windowStats": WINDOW_STATS,
        "featureNames": MODEL_FEATURES,
        "windowSec": metadata["windowSec"],
        "minWindowSec": metadata["minWindowSec"],
        "windowStrideSec": metadata["windowStrideSec"],
        "scaler": {
            "mean": [float(v) for v in scaler.mean_],
            "scale": [float(v) for v in scaler.scale_],
        },
        "baseline": [float(v) for v in baseline],
        "trees": trees,
        "metadata": metadata,
    }
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(
        json.dumps(payload, ensure_ascii=False, separators=(",", ":")),
        encoding="utf-8",
    )
    return payload


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--sample", action="append", type=parse_sample, required=True)
    parser.add_argument(
        "--out",
        default="app/src/main/assets/hybrid_shadow_model_v1.json",
        help="output model JSON path",
    )
    parser.add_argument("--max-iter", type=int, default=61)
    parser.add_argument("--max-depth", type=int, default=6)
    parser.add_argument("--learning-rate", type=float, default=0.08)
    parser.add_argument("--window-sec", type=float, default=3.0)
    parser.add_argument("--window-stride-sec", type=float, default=1.5)
    parser.add_argument("--min-window-sec", type=float, default=1.5)
    args = parser.parse_args()

    recordings = []
    for participant, path in args.sample:
        if not path.exists():
            raise FileNotFoundError(path)
        frame = load_recording(participant, path)
        recordings.append(frame)
        print(f"{participant}: {len(frame)} labelled frames from {path.name}")

    combined = pd.concat(recordings, ignore_index=True)
    x_parts, y_parts, p_parts, t_parts = [], [], [], []
    for _, recording in combined.groupby(["participant", "source", "group"], sort=False):
        x, y, p, t = window_features(
            recording,
            args.window_sec,
            args.window_stride_sec,
            args.min_window_sec,
        )
        x_parts.append(x)
        y_parts.append(y)
        p_parts.append(p)
        t_parts.append(t)
    x_all = np.vstack(x_parts)
    y_all = np.concatenate(y_parts)
    p_all = np.concatenate(p_parts)
    t_all = np.concatenate(t_parts)
    print(
        f"windows={len(y_all)}, features={x_all.shape[1]}, "
        f"people={sorted(set(p_all.tolist()))}"
    )

    participants = sorted(set(p_all.tolist()))
    fold_scores = []
    for held_out in participants:
        train = p_all != held_out
        test = ~train
        scaler = StandardScaler().fit(x_all[train])
        fold_model = HistGradientBoostingClassifier(
            max_iter=args.max_iter,
            max_depth=args.max_depth,
            learning_rate=args.learning_rate,
            class_weight="balanced",
            random_state=0,
            early_stopping=False,
        )
        fold_model.fit(scaler.transform(x_all[train]), y_all[train])
        prediction = fold_model.predict(scaler.transform(x_all[test]))
        score = f1_score(
            y_all[test],
            prediction,
            labels=LABELS,
            average="macro",
            zero_division=0,
        )
        fold_scores.append(round(float(score), 4))
        print(f"leave-one-person-out {held_out}: macro-F1={score:.4f}")
        print(
            classification_report(
                y_all[test],
                prediction,
                labels=LABELS,
                zero_division=0,
                digits=3,
            )
        )

    scaler = StandardScaler().fit(x_all)
    final_model = HistGradientBoostingClassifier(
        max_iter=args.max_iter,
        max_depth=args.max_depth,
        learning_rate=args.learning_rate,
        class_weight="balanced",
        random_state=0,
        early_stopping=False,
    )
    final_model.fit(scaler.transform(x_all), y_all)
    sklearn_probabilities = final_model.predict_proba(scaler.transform(x_all[:64]))
    metadata = {
        "status": "shadow-prototype",
        "trainedAtUtc": datetime.now(timezone.utc).isoformat(),
        "participantCount": len(participants),
        "recordingCount": int(combined["group"].nunique()),
        "labelledFrameCount": int(len(combined)),
        "windowSampleCount": int(len(y_all)),
        "windowSec": args.window_sec,
        "minWindowSec": args.min_window_sec,
        "windowStrideSec": args.window_stride_sec,
        "maxIter": args.max_iter,
        "maxDepth": args.max_depth,
        "learningRate": args.learning_rate,
        "leaveOnePersonOutMacroF1": fold_scores,
        "meanMacroF1": round(float(np.mean(fold_scores)), 4),
        "causalWindow": True,
    }
    payload = export_model(Path(args.out), scaler, final_model, metadata)
    exported_probabilities = predict_from_json(payload, x_all[:64])
    parity_error = float(np.max(np.abs(sklearn_probabilities - exported_probabilities)))
    if parity_error > 1e-7:
        raise RuntimeError(f"tree export parity check failed: {parity_error}")
    print(f"exported: {args.out}")
    print(f"trees={len(payload['trees'])}, parity_max_error={parity_error:.2e}")
    print(
        "mean leave-one-person-out macro-F1="
        f"{metadata['meanMacroF1']:.4f}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
