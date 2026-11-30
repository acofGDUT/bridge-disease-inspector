# 图表

`analyze_diseases.py` 已按下面的默认映射写好 `stats.json` 的 `charts`。直接交给 `render_chart.py`。只有用户指定了别的图型，或要画三年及以上时，才自己写规格。规格里的每个数字都从已有的 `stats.json` 抄，不要重算。

## 默认映射

| 数据 | `charts[].type` |
|---|---|
| 标度分布 | `stacked_hbar` |
| 构件条数 | `hbar`。超过 12 类时脚本收成前 10 加「其他」 |
| 发展趋势 | `percent_stacked_hbar`（脚本传入条数，渲染时换成百分比） |
| 单个数字 | `kpi` |
| 用户要求占比、且类别不超过 5 | `doughnut` |
| 三年及以上的标度或总量 | `line` |

两年对比用分组形式：同一张图里每个年份一个类目或一个系列。不要为了对比去画环形图。

## 色板

标度：未填写 `#B0B0B0`，1 级 `#FAC775`，2 级 `#EF9F27`，3 级 `#E24B4A`，4 级 `#C94F2E`，5 级 `#9B1C1C`。

趋势：新增 `#EF9F27`，发展 `#B4533A`，稳定 `#D3D1C7`，部分维修 `#5B8FA8`，已维修 `#6BAF72`，未找到 `#9A9A9A`，未填写 `#6E6E6E`。

两个年份的非标度系列：较早年份 `#D3D1C7`，较新年份 `#4472C4`。

## 规格

```json
{
  "title": "2024 与 2025 病害对比",
  "subtitle": "单位：条",
  "charts": [
    {
      "type": "stacked_hbar",
      "title": "标度分布",
      "height": 220,
      "labels": ["2024", "2025"],
      "series": [
        {"label": "1 级", "data": [12, 10]},
        {"label": "2 级", "data": [200, 220]}
      ]
    }
  ]
}
```

`data` 里一律是条数。`hbar`、`bar`、`line`、`doughnut`、`percent_stacked_hbar`、`kpi` 同样放在 `charts` 里。`kpi` 的条目是 `items: [{label, value, note}]`。系列要指定颜色时加 `"color": "#4472C4"`。

三年及以上的折线：`labels` 是年份，每个标度一个 `series`，`data` 抄各年 `years[].byLevel`。

```bash
python3 scripts/render_chart.py spec.json -o report.html
```

内联展示时，拆开 HTML 里的 `<section class="chart">`，不要另写一套数据。
