#!/usr/bin/env python3
"""把 query_diseases 的 JSON 汇总成 stats.json。

单年:
    python3 analyze_diseases.py 2025.json -o stats.json --label 2025

两年（第一个文件是较早年份）:
    python3 analyze_diseases.py 2024.json 2025.json -o stats.json \
        --old-label 2024 --new-label 2025

条数以 summary 为准。明细短于 summary.total 时只输出汇总，不做逐条对比。
叙述分档只在逐条对齐可用时给出。不汇总全桥扣分。
"""
import argparse
import json
import sys
import unicodedata
from collections import defaultdict

TREND_ORDER = ["新增", "发展", "稳定", "部分维修", "已维修", "未找到", "未填写"]
LIST_CAP = 30
NARRATIVE_BASIS = "本技能的叙述分档，不是评定标准"
YEAR_COLORS = ["#D3D1C7", "#4472C4", "#70AD47", "#ED7D31"]


def load(path):
    with open(path, encoding="utf-8") as handle:
        data = json.load(handle)
    if isinstance(data, dict) and "diseases" not in data and "summary" not in data:
        inner = data.get("content")
        if isinstance(inner, str):
            data = json.loads(inner)
        elif isinstance(inner, dict):
            data = inner
    if isinstance(data, list):
        data = {"diseases": data}
    if not isinstance(data, dict):
        raise SystemExit("无法识别的 JSON: %s" % path)
    return data


def text(record, *names):
    for name in names:
        if name not in record or record[name] is None:
            continue
        value = str(record[name]).strip()
        if value:
            return value
    return ""


def norm(value):
    normalized = unicodedata.normalize("NFKC", "" if value is None else str(value))
    normalized = normalized.replace("\u3000", "")
    return "".join(normalized.split()).casefold()


def as_int(value, default=0):
    try:
        return int(value)
    except (TypeError, ValueError):
        return default


def level_of(record):
    if "level" not in record or record["level"] is None or record["level"] == "":
        return 0
    return as_int(record["level"], 0)


def parse_count_map(raw):
    counts = {}
    for key, value in (raw or {}).items():
        name = str(key).strip()
        if name in ("", "未填写", "未填写标度"):
            name = "0" if name != "未填写构件" else name
        counts[name] = counts.get(name, 0) + as_int(value)
    return counts


def count_levels(records):
    counts = {}
    for record in records:
        key = str(level_of(record))
        counts[key] = counts.get(key, 0) + 1
    return counts


def count_trends(records):
    counts = {}
    for record in records:
        name = text(record, "developmentTrend") or "未填写"
        counts[name] = counts.get(name, 0) + 1
    return counts


def count_components(records):
    counts = {}
    for record in records:
        name = text(record, "component", "biObjectName") or "未填写构件"
        counts[name] = counts.get(name, 0) + 1
    return counts


def level_at_least_3(by_level):
    total = 0
    for key, value in by_level.items():
        try:
            if int(key) >= 3:
                total += int(value)
        except ValueError:
            continue
    return total


def brief(record, **extra):
    item = {
        "diseaseId": record.get("diseaseId", record.get("id")),
        "component": text(record, "component", "biObjectName") or "未填写构件",
        "position": text(record, "position"),
        "type": text(record, "type") or "未填写类型",
        "level": level_of(record),
        "description": text(record, "description")[:200],
    }
    if "quantity" in record and record["quantity"] is not None:
        item["quantity"] = as_int(record["quantity"])
    trend = text(record, "developmentTrend")
    if trend:
        item["developmentTrend"] = trend
    item.update(extra)
    return item


def cap(items):
    ordered = list(items)
    return ordered[:LIST_CAP], max(0, len(ordered) - LIST_CAP)


def sort_record(record):
    disease_id = record.get("diseaseId", record.get("id"))
    return (level_of(record), as_int(disease_id, 0))


def record_key(record):
    component = norm(text(record, "component", "biObjectName"))
    position = norm(text(record, "position"))
    disease_type = norm(text(record, "type"))
    description = norm(text(record, "description"))
    weak = component == "" and position == "" and description == ""
    return (component, position, disease_type, description), weak


def year_stats(data, label):
    warnings = []
    records = data.get("diseases") or []
    if not isinstance(records, list):
        raise SystemExit("diseases 不是数组")
    summary = data.get("summary") or {}
    if "total" in summary and summary["total"] is not None:
        total = as_int(summary["total"])
        total_source = "summary"
    else:
        total = len(records)
        total_source = "diseases"
    truncated = total > len(records)
    empty = total == 0

    if summary.get("byLevel"):
        by_level = parse_count_map(summary["byLevel"])
        level_partial = False
    else:
        by_level = count_levels(records)
        level_partial = truncated
        if truncated:
            warnings.append("%s 的标度分布来自不完整明细" % label)
    if summary.get("byDevelopmentTrend"):
        by_trend = {str(k).strip() or "未填写": as_int(v) for k, v in summary["byDevelopmentTrend"].items()}
        trend_partial = False
    else:
        by_trend = count_trends(records)
        trend_partial = truncated
        if truncated:
            warnings.append("%s 的发展趋势来自不完整明细" % label)
    if summary.get("byComponent"):
        by_component = {}
        for key, value in summary["byComponent"].items():
            name = str(key).strip() or "未填写构件"
            by_component[name] = by_component.get(name, 0) + as_int(value)
        component_partial = False
    else:
        by_component = count_components(records)
        component_partial = truncated
        if truncated:
            warnings.append("%s 的构件分布来自不完整明细" % label)

    if not truncated and summary.get("byLevel"):
        computed = count_levels(records)
        if computed != by_level:
            warnings.append("%s 的标度汇总与明细不一致，采用 summary" % label)

    if truncated:
        warnings.append("%s 明细不完整，不做逐条对比" % label)

    focus = [brief(record) for record in records if level_of(record) >= 3]
    focus.sort(key=lambda item: (-item["level"], item["component"], as_int(item.get("diseaseId"), 0)))
    if truncated:
        focus_items, focus_omitted = [], 0
    else:
        focus_items, focus_omitted = cap(focus)

    return {
        "label": label,
        "total": total,
        "totalSource": total_source,
        "returned": len(records),
        "truncated": truncated,
        "empty": empty,
        "byLevel": by_level,
        "levelPartial": level_partial,
        "unspecifiedLevel": by_level.get("0", 0),
        "levelAtLeast3": level_at_least_3(by_level),
        "levelAtLeast3Items": focus_items,
        "levelAtLeast3ItemsOmitted": focus_omitted,
        "byTrend": by_trend,
        "trendPartial": trend_partial,
        "byComponent": by_component,
        "componentPartial": component_partial,
        "warnings": warnings,
        "_records": records,
    }


def delta_map(old, new):
    keys = set(old) | set(new)
    return {key: as_int(new.get(key)) - as_int(old.get(key)) for key in sorted(keys, key=str)}


def component_type_rows(old_records, new_records):
    def aggregate(records):
        counts = {}
        display = {}
        for record in records:
            component = text(record, "component", "biObjectName") or "未填写构件"
            disease_type = text(record, "type") or "未填写类型"
            key = (norm(component), norm(disease_type))
            counts[key] = counts.get(key, 0) + 1
            display.setdefault(key, (component, disease_type))
        return counts, display

    old_counts, old_display = aggregate(old_records)
    new_counts, new_display = aggregate(new_records)
    rows = []
    for key in set(old_counts) | set(new_counts):
        component, disease_type = new_display.get(key) or old_display[key]
        old_count = old_counts.get(key, 0)
        new_count = new_counts.get(key, 0)
        rows.append({
            "component": component,
            "type": disease_type,
            "old": old_count,
            "new": new_count,
            "delta": new_count - old_count,
        })
    rows.sort(key=lambda row: (-abs(row["delta"]), row["component"], row["type"]))
    return rows


def narrative(only_new, only_old):
    if only_new == 0 and only_old == 0:
        return "基本持平"
    span = max(only_new, only_old)
    if abs(only_new - only_old) / span <= 0.2:
        return "基本持平"
    if only_old >= 1.5 * only_new:
        return "病害条数明显减少"
    if only_new >= 1.5 * only_old:
        return "病害条数明显增多"
    if only_new > only_old:
        return "病害条数略有增多"
    return "病害条数略有减少"


def empty_narrative(old, new):
    if old["empty"] and new["empty"]:
        return "两年都无检测记录"
    if old["empty"]:
        return "%s无检测记录" % old["label"]
    if new["empty"]:
        return "%s无检测记录" % new["label"]
    return None


def match_rows(old_records, new_records):
    old_groups = defaultdict(list)
    new_groups = defaultdict(list)
    unaligned = []
    for record in old_records:
        key, weak = record_key(record)
        if weak:
            unaligned.append(brief(record, side="old"))
        else:
            old_groups[key].append(record)
    for record in new_records:
        key, weak = record_key(record)
        if weak:
            unaligned.append(brief(record, side="new"))
        else:
            new_groups[key].append(record)

    level_up = []
    level_down = []
    level_same = 0
    only_new = []
    only_old = []
    for key in set(old_groups) | set(new_groups):
        old_list = sorted(old_groups.get(key, []), key=sort_record)
        new_list = sorted(new_groups.get(key, []), key=sort_record)
        for old_record, new_record in zip(old_list, new_list):
            old_level = level_of(old_record)
            new_level = level_of(new_record)
            if new_level == old_level:
                level_same += 1
                continue
            item = brief(new_record, oldLevel=old_level, newLevel=new_level,
                         oldDiseaseId=old_record.get("diseaseId", old_record.get("id")))
            if new_level > old_level:
                level_up.append(item)
            else:
                level_down.append(item)
        only_old.extend(brief(record) for record in old_list[len(new_list):])
        only_new.extend(brief(record) for record in new_list[len(old_list):])

    level_up.sort(key=lambda item: (-item["newLevel"], item["component"]))
    level_down.sort(key=lambda item: (item["newLevel"], item["component"]))
    only_new.sort(key=lambda item: (-item["level"], item["component"]))
    only_old.sort(key=lambda item: (-item["level"], item["component"]))
    return {
        "levelUp": level_up,
        "levelDown": level_down,
        "levelSame": level_same,
        "onlyNew": only_new,
        "onlyOld": only_old,
        "unaligned": unaligned,
    }


def row_match(old, new):
    empty_text = empty_narrative(old, new)
    if old["truncated"] or new["truncated"]:
        return {
            "available": False,
            "reason": "明细被截断，只比较汇总",
            "narrative": None,
        }
    if empty_text:
        return {
            "available": False,
            "reason": "某一年没有检测记录，不做逐条对比",
            "narrative": empty_text,
        }
    matched = match_rows(old["_records"], new["_records"])
    text_value = narrative(len(matched["onlyNew"]), len(matched["onlyOld"]))
    up_items, up_omitted = cap(matched["levelUp"])
    down_items, down_omitted = cap(matched["levelDown"])
    new_items, new_omitted = cap(matched["onlyNew"])
    old_items, old_omitted = cap(matched["onlyOld"])
    weak_items, weak_omitted = cap(matched["unaligned"])
    return {
        "available": True,
        "reason": None,
        "narrative": text_value,
        "narrativeBasis": NARRATIVE_BASIS,
        "matched": matched["levelSame"] + len(matched["levelUp"]) + len(matched["levelDown"]),
        "levelSame": matched["levelSame"],
        "levelUp": len(matched["levelUp"]),
        "levelDown": len(matched["levelDown"]),
        "onlyNew": len(matched["onlyNew"]),
        "onlyOld": len(matched["onlyOld"]),
        "unaligned": len(matched["unaligned"]),
        "levelUpItems": up_items,
        "levelUpItemsOmitted": up_omitted,
        "levelDownItems": down_items,
        "levelDownItemsOmitted": down_omitted,
        "onlyNewItems": new_items,
        "onlyNewItemsOmitted": new_omitted,
        "onlyOldItems": old_items,
        "onlyOldItemsOmitted": old_omitted,
        "unalignedItems": weak_items,
        "unalignedItemsOmitted": weak_omitted,
    }


def percent_change(new, old):
    if not old:
        return None
    return round((new - old) / old * 100, 1)


def compare(old, new):
    result = {
        "totalDelta": new["total"] - old["total"],
        "totalDeltaPercent": percent_change(new["total"], old["total"]),
        "byLevelDelta": delta_map(old["byLevel"], new["byLevel"]),
        "byTrendDelta": delta_map(old["byTrend"], new["byTrend"]),
        "byComponentDelta": delta_map(old["byComponent"], new["byComponent"]),
        "componentType": None,
        "rowMatch": row_match(old, new),
    }
    if not any((old["truncated"], new["truncated"], old["empty"], new["empty"])):
        result["componentType"] = component_type_rows(old["_records"], new["_records"])
    return result


def hbar_height(count):
    return max(240, min(800, 56 + count * 28))


def ordered_trends(years):
    present = set()
    for year in years:
        for name, count in year["byTrend"].items():
            if count:
                present.add(name)
    ordered = [name for name in TREND_ORDER if name in present]
    ordered.extend(sorted(name for name in present if name not in TREND_ORDER))
    return ordered


def collapse_components(years):
    scores = {}
    for year in years:
        for name, count in year["byComponent"].items():
            scores[name] = max(scores.get(name, 0), count)
    names = sorted(scores, key=lambda name: (-scores[name], name))
    if len(names) <= 12:
        return names, set()
    return names[:10] + ["其他"], set(names[10:])


def component_data(year, names, rest):
    data = []
    for name in names:
        if name == "其他":
            data.append(sum(year["byComponent"].get(item, 0) for item in rest))
        else:
            data.append(year["byComponent"].get(name, 0))
    return data


def make_charts(years):
    charts = []
    items = []
    for index, year in enumerate(years):
        notes = ["标度≥3：%d" % year["levelAtLeast3"]]
        if year["empty"]:
            notes.append("无检测记录")
        items.append({
            "label": "%s 病害条数" % year["label"],
            "value": str(year["total"]),
            "note": "；".join(notes),
        })
    if len(years) == 2:
        change = percent_change(years[1]["total"], years[0]["total"])
        if change is not None:
            items[1]["note"] = "%+.1f%%；%s" % (change, items[1]["note"])
    charts.append({"type": "kpi", "title": "概览", "items": items})

    level_defs = []
    if any(year["byLevel"].get("0", 0) for year in years):
        level_defs.append(("0", "未填写标度"))
    level_defs.extend((str(level), "%d 级" % level) for level in range(1, 6))
    level_title = "标度分布"
    if any(year["levelPartial"] for year in years):
        level_title += "（明细不完整）"
    charts.append({
        "type": "stacked_hbar",
        "title": level_title,
        "height": 220 if len(years) < 3 else 320,
        "labels": [year["label"] for year in years],
        "series": [
            {"label": label, "data": [year["byLevel"].get(key, 0) for year in years]}
            for key, label in level_defs
        ],
    })

    names, rest = collapse_components(years)
    if names:
        component_title = "构件病害条数"
        if any(year["componentPartial"] for year in years):
            component_title += "（明细不完整）"
        series = []
        for index, year in enumerate(years):
            item = {"label": year["label"], "data": component_data(year, names, rest)}
            if index < len(YEAR_COLORS):
                item["color"] = YEAR_COLORS[index]
            series.append(item)
        charts.append({
            "type": "hbar",
            "title": component_title,
            "height": hbar_height(len(names)),
            "labels": names,
            "series": series,
        })

    trends = ordered_trends(years)
    if trends and not any(year["trendPartial"] for year in years):
        charts.append({
            "type": "percent_stacked_hbar",
            "title": "发展趋势构成",
            "height": 220 if len(years) < 3 else 320,
            "labels": [year["label"] for year in years],
            "series": [
                {"label": name, "data": [year["byTrend"].get(name, 0) for year in years]}
                for name in trends
            ],
        })
    return charts


def public_year(year):
    copied = dict(year)
    copied.pop("_records", None)
    return copied


def print_report(stats):
    print("单位: 条")
    for year in stats["years"]:
        print("%s: %d 条（%s） 标度≥3: %d%s" % (
            year["label"], year["total"], year["totalSource"], year["levelAtLeast3"],
            " 无检测记录" if year["empty"] else " 明细不完整" if year["truncated"] else ""))
    comparison = stats.get("comparison")
    if not comparison:
        for warning in stats["warnings"]:
            print("WARNING:", warning)
        return
    percent = comparison["totalDeltaPercent"]
    percent_text = "—" if percent is None else "%+.1f%%" % percent
    print("总量变化: %+d (%s)" % (comparison["totalDelta"], percent_text))
    row_match_result = comparison["rowMatch"]
    if row_match_result.get("available"):
        print("逐条: 今年多出 %d，今年未再出现 %d，标度上升 %d，标度下降 %d，未能对齐 %d" % (
            row_match_result["onlyNew"], row_match_result["onlyOld"], row_match_result["levelUp"],
            row_match_result["levelDown"], row_match_result["unaligned"]))
        print("叙述分档: %s（%s）" % (row_match_result["narrative"], NARRATIVE_BASIS))
    else:
        print("逐条对比未做: %s" % row_match_result.get("reason"))
        if row_match_result.get("narrative"):
            print("叙述: %s" % row_match_result["narrative"])
    rows = comparison.get("componentType") or []
    if rows:
        print("构件×病害类型增减 Top 10:")
        for row in rows[:10]:
            print("  %s / %s  %d → %d (%+d)" % (
                row["component"], row["type"], row["old"], row["new"], row["delta"]))
    for warning in stats["warnings"]:
        print("WARNING:", warning)


def build(paths, labels, title):
    loaded = [load(path) for path in paths]
    years = [year_stats(data, label) for data, label in zip(loaded, labels)]
    warnings = []
    for year in years:
        warnings.extend(year["warnings"])
    stats = {
        "unit": "条",
        "narrativeBasis": NARRATIVE_BASIS,
        "title": title,
        "subtitle": "单位：条",
        "sources": list(paths),
        "years": [public_year(year) for year in years],
        "comparison": compare(years[0], years[1]) if len(years) == 2 else None,
        "warnings": warnings,
    }
    stats["charts"] = make_charts(years)
    return stats


def main():
    parser = argparse.ArgumentParser(description="汇总桥梁病害 JSON")
    parser.add_argument("json_files", nargs="+")
    parser.add_argument("-o", dest="out")
    parser.add_argument("--label", help="单年标签")
    parser.add_argument("--old-label", default="去年")
    parser.add_argument("--new-label", default="今年")
    parser.add_argument("--title")
    args = parser.parse_args()
    if len(args.json_files) > 2:
        raise SystemExit("一次最多对比两年。三年及以上请分年运行，折线图另写规格。")
    if len(args.json_files) == 1:
        labels = [args.label or args.new_label]
        title = args.title or ("%s 病害统计" % labels[0])
    else:
        labels = [args.old_label, args.new_label]
        title = args.title or ("%s 与 %s 病害对比" % (labels[0], labels[1]))
        print("对比顺序: %s = %s，%s = %s" % (
            args.json_files[0], labels[0], args.json_files[1], labels[1]))
    try:
        stats = build(args.json_files, labels, title)
    except OSError as exc:
        raise SystemExit("读文件失败: %s" % exc) from exc
    except json.JSONDecodeError as exc:
        raise SystemExit("JSON 无法解析: %s" % exc) from exc
    print_report(stats)
    if args.out:
        with open(args.out, "w", encoding="utf-8") as handle:
            json.dump(stats, handle, ensure_ascii=False, indent=2)
            handle.write("\n")
        print("saved:", args.out)


if __name__ == "__main__":
    main()
