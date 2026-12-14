"""Summarize exported hybrid shadow logs.

This is a phase-1 diagnostic: it compares model output with the existing rule
state. Agreement is not accuracy; phase-2 still needs human-reviewed truth.
"""

from __future__ import annotations

import argparse
from pathlib import Path

import pandas as pd


MODEL_TO_RULE = {
    "normal": "NORMAL",
    "head_down": "HEAD_DOWN",
    "distracted_left": "DISTRACTED_LEFT",
    "distracted_right": "DISTRACTED_RIGHT",
    "drowsy": "DROWSY",
    "away": "AWAY",
}


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--csv", required=True)
    parser.add_argument("--out", default=None)
    args = parser.parse_args()
    frame = pd.read_csv(args.csv)
    required = {"ruleState", "modelLabel", "modelConfidence", "p_normal", "p_head_down"}
    missing = sorted(required - set(frame.columns))
    if missing:
        raise ValueError(f"missing columns: {missing}")

    frame["modelRule"] = frame["modelLabel"].map(MODEL_TO_RULE).fillna("UNKNOWN")
    compatible = frame[frame["modelRule"] != "UNKNOWN"].copy()
    compatible["agree"] = compatible["ruleState"] == compatible["modelRule"]
    agreement = float(compatible["agree"].mean()) if len(compatible) else 0.0

    lines = [
        f"rows={len(frame)}",
        f"compatible_rows={len(compatible)}",
        f"rule_model_agreement={agreement:.3f}",
        f"mean_model_confidence={frame['modelConfidence'].mean():.3f}",
        "",
        "rows by model label:",
        frame["modelLabel"].value_counts().to_string(),
        "",
        "compatible rows by rule state:",
        compatible["ruleState"].value_counts().to_string(),
        "",
        "rule state x model label:",
        pd.crosstab(compatible["ruleState"], compatible["modelRule"]).to_string(),
    ]
    if len(compatible):
        mismatches = compatible[~compatible["agree"]]
        if len(mismatches):
            lines += [
                "",
                "top mismatches:",
                mismatches.groupby(["ruleState", "modelRule"]).size()
                .sort_values(ascending=False)
                .head(12)
                .to_string(),
            ]
    report = "\n".join(lines) + "\n"
    print(report)
    if args.out:
        Path(args.out).write_text(report, encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
