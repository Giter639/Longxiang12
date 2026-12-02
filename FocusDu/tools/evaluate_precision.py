#!/usr/bin/env python3
"""X41 端侧精度评测脚本（PC 侧）。

输入：
  1. samples.csv      —— 用 App「设置 → 导出精度样本」或 adb pull 取出的落盘样本
  2. truth.json       —— 人工标注真值（格式见下）

输出：
  每类风险（低头/偏近/困倦/离屏）的 精确率 / 召回率 / F1，以及 Markdown 表格

truth.json 格式（时间为视频内毫秒，从 0 开始）：
{
  "recording": "d1_normal_then_head_down.mp4",
  "spans": [
    {"label": "headDown", "startMs": 12000, "endMs": 45000},
    {"label": "near",     "startMs": 60000, "endMs": 78000}
  ]
}

label 取值（与 App 内 VisionSample.state / distanceBand / drowsiness 对齐）：
  headDown / near / drowsy / offScreen
  也支持 "state:HEAD_DOWN" 这类精确匹配写法

用法：
  python evaluate_precision.py --samples samples.csv --truth truth.json
  python evaluate_precision.py --samples samples.csv --truth-dir truths/   # 批量
"""
import argparse
import csv
import json
import os
import sys
from collections import defaultdict

# 标签提取规则：把一个样本行映射成各类别是否命中
LABEL_RULES = {
    "headDown": lambda r: r.get("state") == "HEAD_DOWN",
    "near": lambda r: r.get("distanceBand") in ("near", "veryNear"),
    "drowsy": lambda r: r.get("drowsiness") in ("mild", "moderate", "severe"),
    "offScreen": lambda r: r.get("state") == "OFF_SCREEN",
}
LABELS = list(LABEL_RULES.keys())


def load_samples(path):
    with open(path, encoding="utf-8") as f:
        return list(csv.DictReader(f))


def to_spans(rows, label, merge_gap_ms=2000):
    """把逐样本命中压缩成区间（与 Kotlin 端 toSpans 同口径）"""
    hit = LABEL_RULES[label]
    spans, cur_start, cur_end, in_run = [], None, None, False
    for r in rows:
        ts = int(float(r["atMs"]))
        if hit(r):
            if not in_run:
                cur_start, in_run = ts, True
            cur_end = ts
        else:
            if in_run:
                spans.append((cur_start, cur_end))
                in_run = False
    if in_run:
        spans.append((cur_start, cur_end))

    # 合并同类碎片
    merged = []
    for s, e in spans:
        if merged and s - merged[-1][1] <= merge_gap_ms:
            merged[-1] = (merged[-1][0], e)
        else:
            merged.append((s, e))
    return merged


def score(pred, truth, tol=2000):
    """区间重叠判定，一个预测不能命中两条真值。返回 (tp, fn, fp)"""
    used, tp = set(), 0
    for ts, te in truth:
        found = -1
        for i, (ps, pe) in enumerate(pred):
            if i in used:
                continue
            if ps - tol <= te and pe + tol >= ts:
                found = i
                break
        if found >= 0:
            used.add(found)
            tp += 1
    return tp, len(truth) - tp, len(pred) - len(used)


def fmt(v):
    return "—" if v is None else f"{v * 100:.1f}%"


def ratio(a, b):
    return None if b == 0 else a / b


def evaluate(samples_path, truth_path):
    rows = load_samples(samples_path)
    truth = json.load(open(truth_path, encoding="utf-8"))
    truth_by_label = defaultdict(list)
    for s in truth["spans"]:
        truth_by_label[s["label"]].append((s["startMs"], s["endMs"]))

    out = []
    for label in LABELS:
        pred = to_spans(rows, label)
        tru = truth_by_label.get(label, [])
        tp, fn, fp = score(pred, tru)
        recall = ratio(tp, tp + fn)
        precision = ratio(tp, tp + fp)
        f1 = None if not recall or not precision else 2 * recall * precision / (recall + precision)
        out.append({
            "label": label,
            "truth": len(tru),
            "predicted": len(pred),
            "tp": tp, "fn": fn, "fp": fp,
            "recall": recall, "precision": precision, "f1": f1,
        })
    return out, truth.get("recording", os.path.basename(truth_path))


def print_table(results, recording):
    print(f"\n录制：{recording}")
    print(f"{'类别':<10} {'真值数':>6} {'预测数':>6} {'TP':>4} {'FN':>4} {'FP':>4} {'召回':>8} {'精确':>8} {'F1':>8}")
    print("-" * 72)
    for r in results:
        print(f"{r['label']:<10} {r['truth']:>6} {r['predicted']:>6} {r['tp']:>4} "
              f"{r['fn']:>4} {r['fp']:>4} {fmt(r['recall']):>8} {fmt(r['precision']):>8} {fmt(r['f1']):>8}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--samples", required=True, help="导出的样本 CSV")
    ap.add_argument("--truth", help="单个真值 json")
    ap.add_argument("--truth-dir", help="真值目录（批量）")
    ap.add_argument("--merge-gap-ms", type=int, default=2000)
    args = ap.parse_args()

    if not args.truth and not args.truth_dir:
        ap.error("需要 --truth 或 --truth-dir")

    truth_files = ([args.truth] if args.truth
                   else sorted(os.path.join(args.truth_dir, f)
                               for f in os.listdir(args.truth_dir) if f.endswith(".json")))

    all_results = {label: [0, 0, 0] for label in LABELS}  # tp, fn, fp
    for tf in truth_files:
        results, recording = evaluate(args.samples, tf)
        print_table(results, recording)
        for r in results:
            all_results[r["label"]][0] += r["tp"]
            all_results[r["label"]][1] += r["fn"]
            all_results[r["label"]][2] += r["fp"]

    print("\n===== 汇总（micro 平均）=====")
    print(f"{'类别':<10} {'召回':>8} {'精确':>8} {'F1':>8}")
    print("-" * 40)
    for label, (tp, fn, fp) in all_results.items():
        recall = ratio(tp, tp + fn)
        precision = ratio(tp, tp + fp)
        f1 = None if not recall or not precision else 2 * recall * precision / (recall + precision)
        print(f"{label:<10} {fmt(recall):>8} {fmt(precision):>8} {fmt(f1):>8}")
    print("\n建议答辩口径：召回率体现「该报的有没有报」，精确率体现「报的准不准」。")


if __name__ == "__main__":
    sys.exit(main())