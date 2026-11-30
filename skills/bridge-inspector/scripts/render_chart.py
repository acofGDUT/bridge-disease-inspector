#!/usr/bin/env python3
"""把 stats.json 或图表规格渲染成独立 HTML。

    python3 render_chart.py stats.json -o report.html

data 一律是条数。percent_stacked_hbar 在这里换成合计为 100 的百分比。
每张图包在 <section class="chart"> 里，可整段拿去内联展示。
"""
import argparse
import html
import json
import math
import re
import sys

LEVEL_COLORS = {
    "未填写标度": "#B0B0B0",
    "0 级": "#B0B0B0",
    "1 级": "#FAC775",
    "2 级": "#EF9F27",
    "3 级": "#E24B4A",
    "4 级": "#C94F2E",
    "5 级": "#9B1C1C",
}
TREND_COLORS = {
    "新增": "#EF9F27",
    "发展": "#B4533A",
    "稳定": "#D3D1C7",
    "部分维修": "#5B8FA8",
    "已维修": "#6BAF72",
    "未找到": "#9A9A9A",
    "未填写": "#6E6E6E",
}
DEFAULT_COLORS = ["#4472C4", "#ED7D31", "#70AD47", "#5B9BD5", "#A5A5A5", "#FFC000"]
CHART_TYPES = {"stacked_hbar", "hbar", "bar", "line", "doughnut", "percent_stacked_hbar"}
CDN = "https://cdnjs.cloudflare.com/ajax/libs/Chart.js/4.4.1/chart.umd.js"


def js(value):
    return json.dumps(value, ensure_ascii=False).replace("<", "\\u003c")


def color_for(label, index):
    text = str(label).strip()
    matched = re.fullmatch(r"([0-5]) 级", text)
    if matched:
        return LEVEL_COLORS[matched.group(1) + " 级"]
    if text in LEVEL_COLORS:
        return LEVEL_COLORS[text]
    if text in TREND_COLORS:
        return TREND_COLORS[text]
    return DEFAULT_COLORS[index % len(DEFAULT_COLORS)]


def series_color(series, index):
    chosen = series.get("color")
    if isinstance(chosen, str) and re.fullmatch(r"#[0-9A-Fa-f]{6}", chosen):
        return chosen
    return color_for(series.get("label", ""), index)


def to_percents(counts):
    total = sum(counts)
    if total <= 0:
        return [0.0 for _ in counts]
    quotas = [count * 1000 / total for count in counts]
    base = [math.floor(quota) for quota in quotas]
    leftover = int(round(1000 - sum(base)))
    order = sorted(range(len(counts)), key=lambda i: (-(quotas[i] - base[i]), -counts[i], i))
    for step in range(max(0, leftover)):
        base[order[step % len(base)]] += 1
    return [value / 10 for value in base]


def dataset(series, index, labels, chart_type, values):
    color = series_color(series, index)
    item = {
        "label": series.get("label", ""),
        "data": values,
    }
    if chart_type == "doughnut":
        item["backgroundColor"] = [color_for(label, i) for i, label in enumerate(labels)]
    elif chart_type == "line":
        item["borderColor"] = color
        item["backgroundColor"] = color
        item["fill"] = False
        item["tension"] = 0.2
    else:
        item["backgroundColor"] = color
        item["borderColor"] = color
    return item


def chart_config(chart, index):
    chart_type = chart["type"]
    labels = chart.get("labels") or []
    series = chart.get("series") or []
    for item in series:
        data = item.get("data") or []
        if len(data) != len(labels):
            raise SystemExit("图表「%s」的系列「%s」长度与类目不一致" % (
                chart.get("title", index), item.get("label", "")))
    converted = []
    if chart_type == "percent_stacked_hbar":
        columns = list(zip(*(item.get("data") or [] for item in series))) if series else []
        percents = [to_percents(list(column)) for column in columns]
        for series_index in range(len(series)):
            converted.append([column[series_index] for column in percents] if percents else [])
    else:
        converted = [item.get("data") or [] for item in series]
    js_type = "bar" if chart_type in ("stacked_hbar", "hbar", "percent_stacked_hbar", "bar") else chart_type
    if chart_type == "line":
        js_type = "line"
    datasets = [
        dataset(item, series_index, labels, chart_type, converted[series_index])
        for series_index, item in enumerate(series)
    ]
    stacked = "true" if chart_type in ("stacked_hbar", "percent_stacked_hbar") else "false"
    index_axis = "'y'" if chart_type in ("stacked_hbar", "hbar", "percent_stacked_hbar") else "'x'"
    max_option = ", max: 100" if chart_type == "percent_stacked_hbar" else ""
    if chart_type in ("doughnut", "line"):
        options = "{ responsive: true, maintainAspectRatio: false }"
    else:
        options = ("{ responsive: true, maintainAspectRatio: false, indexAxis: %s, "
                   "scales: { x: { stacked: %s, beginAtZero: true%s }, y: { stacked: %s, beginAtZero: true } } }"
                   % (index_axis, stacked, max_option, stacked))
    canvas = "c%d" % index
    title = chart.get("title") or "图表"
    height = int(chart.get("height") or 320)
    body = (
        '<section class="chart">\n'
        "<h2>%s</h2>\n"
        '<div class="plot" style="height:%dpx">\n'
        '<canvas id="%s" role="img" aria-label="%s"></canvas>\n'
        "</div>\n"
        '<script src="%s"></script>\n'
        "<script>new Chart(document.getElementById(%s), { type: %s, data: { labels: %s, datasets: %s }, options: %s });</script>\n"
        "</section>"
    ) % (
        html.escape(title),
        height,
        canvas,
        html.escape(title),
        CDN,
        js(canvas),
        js(js_type),
        js(labels),
        js(datasets),
        options,
    )
    return body


def kpi_section(chart):
    cards = []
    for item in chart.get("items") or []:
        cards.append(
            '<div class="kpi"><div class="kpi-label">%s</div>'
            '<div class="kpi-value">%s</div><div class="kpi-note">%s</div></div>' % (
                html.escape(str(item.get("label", ""))),
                html.escape(str(item.get("value", ""))),
                html.escape(str(item.get("note", ""))),
            )
        )
    title = chart.get("title") or "概览"
    return '<section class="chart">\n<h2>%s</h2>\n<div class="kpis">%s</div>\n</section>' % (
        html.escape(title), "".join(cards))


def render(spec):
    charts = spec.get("charts") or []
    if not charts:
        raise SystemExit("规格里没有 charts")
    parts = []
    for index, chart in enumerate(charts):
        chart_type = chart.get("type")
        if chart_type == "kpi":
            parts.append(kpi_section(chart))
        elif chart_type in CHART_TYPES:
            if not chart.get("series"):
                continue
            parts.append(chart_config(chart, index))
        else:
            raise SystemExit("不认识的图表类型: %s" % chart_type)
    title = html.escape(str(spec.get("title") or "桥梁病害"))
    subtitle = html.escape(str(spec.get("subtitle") or "单位：条"))
    return (
        "<!DOCTYPE html>\n<html lang=\"zh-CN\">\n<head>\n<meta charset=\"utf-8\">\n"
        "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<title>"
        + title + "</title>\n<style>\n"
        "body { font-family: \"PingFang SC\", \"Microsoft YaHei\", sans-serif; margin: 24px; color: #1a1a1a; background: #fff; }\n"
        "h1 { font-size: 20px; margin: 0 0 8px; }\n"
        "h2 { font-size: 16px; margin: 0 0 8px; }\n"
        ".subtitle, .footnote { color: #666; font-size: 13px; }\n"
        ".chart { margin: 0 0 28px; }\n"
        ".plot { position: relative; width: 100%; }\n"
        ".kpis { display: flex; flex-wrap: wrap; gap: 12px; }\n"
        ".kpi { flex: 1; min-width: 140px; border: 1px solid #e0e0e0; border-radius: 8px; padding: 12px 16px; }\n"
        ".kpi-label, .kpi-note { font-size: 12px; color: #666; }\n"
        ".kpi-value { font-size: 28px; font-weight: 600; margin: 4px 0; }\n"
        "</style>\n</head>\n<body>\n<h1>" + title + "</h1>\n<p class=\"subtitle\">" + subtitle
        + "</p>\n" + "\n".join(parts)
        + "\n<p class=\"footnote\">单位为条。在线查看需要加载 Chart.js。</p>\n</body>\n</html>\n"
    )


def main():
    parser = argparse.ArgumentParser(description="渲染桥梁病害图表")
    parser.add_argument("spec")
    parser.add_argument("-o", dest="out", default="report.html")
    args = parser.parse_args()
    try:
        with open(args.spec, encoding="utf-8") as handle:
            spec = json.load(handle)
    except OSError as exc:
        raise SystemExit("读文件失败: %s" % exc) from exc
    except json.JSONDecodeError as exc:
        raise SystemExit("JSON 无法解析: %s" % exc) from exc
    html_text = render(spec)
    with open(args.out, "w", encoding="utf-8") as handle:
        handle.write(html_text)
    print("saved:", args.out)


if __name__ == "__main__":
    main()
