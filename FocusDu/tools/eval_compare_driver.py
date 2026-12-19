"""Train multiple hybrid shadow model versions and emit a model manifest.

This is a thin driver around tools/train_hybrid_shadow.py; it does not retrain or
change the model algorithm. Each version is a real HistGradientBoosting fit with a
different max_iter (boosting rounds).
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dataset-dir", default="docs/评测/datasets")
    parser.add_argument("--models-dir", default="docs/评测/models")
    parser.add_argument("--dataset-version", default="v1")
    parser.add_argument("--versions", default="20,40,61")
    args = parser.parse_args()

    root = Path(__file__).resolve().parents[1]
    dataset_dir = (root / args.dataset_dir).resolve()
    models_dir = (root / args.models_dir).resolve()
    models_dir.mkdir(parents=True, exist_ok=True)

    raw_dir = dataset_dir / "raw"
    samples = [
        f"--sample=trainA={(raw_dir / 'trainA.csv').as_posix()}",
        f"--sample=trainB={(raw_dir / 'trainB.csv').as_posix()}",
    ]
    versions = [v.strip() for v in args.versions.split(",") if v.strip()]
    entries = []
    for version in versions:
        out = models_dir / f"hybrid_shadow_model_v1_i{version}_{args.dataset_version}.json"
        command = [
            sys.executable,
            str(root / "tools" / "train_hybrid_shadow.py"),
            *samples,
            "--max-iter", version,
            "--out", str(out),
        ]
        print("running:", " ".join(command))
        subprocess.run(command, check=True, cwd=root)
        payload = json.loads(out.read_text(encoding="utf-8"))
        metadata = payload.get("metadata", {})
        entries.append({
            "version": f"v1_i{version}",
            "datasetVersion": args.dataset_version,
            "maxIter": int(version),
            "maxDepth": metadata.get("maxDepth"),
            "learningRate": metadata.get("learningRate"),
            "modelPath": str(out.relative_to(root)).replace("\\", "/"),
            "meanMacroF1": metadata.get("meanMacroF1"),
            "leaveOnePersonOutMacroF1": metadata.get("leaveOnePersonOutMacroF1"),
            "trainedAtUtc": metadata.get("trainedAtUtc", datetime.now(timezone.utc).isoformat()),
        })

    manifest = {
        "datasetVersion": args.dataset_version,
        "trainParticipants": ["trainA", "trainB"],
        "evalParticipants": ["evalC"],
        "versions": entries,
    }
    manifest_path = models_dir / "manifest.json"
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"manifest written: {manifest_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())