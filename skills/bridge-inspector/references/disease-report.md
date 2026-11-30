# 病害报告

单年统计和两年对比走同一条流程。条数、占比、增减只使用 `scripts/analyze_diseases.py` 写出的 `stats.json`，不要在对话里另行加总，也不要自己套倍数做评判。

## 步骤

### 1. 确定桥和年份

- 先 `whoami`。未登录时让用户完成授权，不要连续重试。
- `search_bridges` 定位桥梁。同名桥先问清是哪一座。父桥（`isLeaf` 为 false）按叶子桥分别统计，左右幅不要合并。
- 年份以用户指定的为准。没指定时，单年用该桥最新检测年；对比用最新年和它的前一年。

### 2. 取数

字段见 [mcp-api.md](mcp-api.md)。

- 查病害时带上 `year`。`year` 是项目年份。汇总以返回的 `summary` 为准，它覆盖全部记录。
- `message` 为「未找到指定的桥梁」时说明桥不存在，不要跑脚本，也不要写成 0 条病害。`message` 为「这座桥没有病害记录」时写这座桥没有病害，不要按年份各写一遍「无检测记录」。`summary.unknownYear` 大于 0 时单独说明这些病害没有项目年份，不要算进该年。传了年份得到 0 条时按 `message` 和 `bridgeYears` 写，不要把其他年份或未知年份说成这一年是 0。
- 评定等级和得分用 `get_bridge_evaluation`，年份与病害一致。`evaluated` 为 false 时按返回的 `message` 说明，不要写成 0 分。
- 只要条数和分布、不要清单或逐条对比时，传 `summaryOnly=true`。返回 `summaryOnly` 为 true 时汇总已完整，不要因为 `total` 大于 `returned` 再查明细。
- 要出图、清单或跨年逐条对比时不要传 `summaryOnly`。`summary.total` 大于 `summary.returned` 时，用 `limit` 等于 `summary.total` 再查一次，把完整 JSON 存成文件。接口没有 200 条的上限。
- 工具结果若已落成文件，把该文件交给脚本，不要把明细抄进对话。
- 用户给的是去年报告或表格时，先映射成 mcp-api.md 中的 JSON。映射不上的列留空，并在报告里写明来源。不要为了填字段去猜测。

### 3. 计算

在本 skill 目录执行。两个文件时，**第一个是较早年份，第二个是较新年份**。

```bash
python3 scripts/analyze_diseases.py 2024.json 2025.json \
  -o stats.json --old-label 2024 --new-label 2025
```

单年只传一个文件，并用 `--label`。一次最多两年。三年及以上先按年分别运行；折线图的规格见 [chart-recipes.md](chart-recipes.md)，数据从各年的 `stats.json` 抄录。

### 4. 出图

用户指定了图型就按用户的来，否则用 `stats.json` 里的 `charts`。规格见 [chart-recipes.md](chart-recipes.md)。

```bash
python3 scripts/render_chart.py stats.json -o report.html
```

- 需要文件时，把 `report.html` 交给用户。页面依赖 Chart.js CDN，离线打不开。
- 要内联显示时，按 `report.html` 里的 `<section class="chart">` 拆开逐段展示，段与段之间写一句结论。不要重新录入图中的数字。
- 跑不了脚本时，把 `stats.json` 的汇总写成 Markdown 表，不要手画一套新数。

### 5. 成文

先写口径和结论，再放图和清单。章节见下文「报告结构」。

## 口径

| 项 | 规定 |
|---|---|
| 计数 | 按条，与 `summary` 一致。`quantity` 只出现在单条明细里，不拿来加权 |
| 扣分 | `deductPoints` 只是单条病害按表 4.1.1 现算的扣分。没有该字段就是没算出来，不要当成 0。不要把各条加总写进报告。全桥相加没有评定意义，不能和系统得分对比或相减 |
| 评定得分 | 用 `get_bridge_evaluation` 的 `overall.systemLevel`、`overall.systemScore`，以及 `structures` 里的等级和得分。`overall.level` 不在就是没填人工等级 |
| 发展趋势 | 稳定、发展、新增、已维修、部分维修、未找到，以及未填写。出现哪种列哪种 |
| 标度 0 | 写成「未填写标度」 |
| 重点病害 | 标度 ≥ 3，条数用 `years[].levelAtLeast3` |
| 跨年 | 不用 `diseaseId`。逐条结论只用 `comparison.rowMatch` 的「今年多出」「今年未再出现」「标度上升」「标度下降」。不把「未再出现」写成已修复 |
| 叙述分档 | 只引用 `comparison.rowMatch.narrative`，并说明这不是评定标准 |
| 空数据 | 先看工具 `message`。桥不存在或全桥没有病害时按原文写。确认这一年的项目下没有病害后，`years[].empty` 为 true 才写「该年份无检测记录」 |
| 截断 | `truncated` 为 true 时只写汇总，不写逐条对比 |

报告里的评定等级和得分只来自 `get_bridge_evaluation`。`evaluated` 为 false 时写返回的 `message`，不要写成 0 分。

## 报告结构

先写第 1 节和第 2 节，再放图。每节用 `stats.json` 里的数。`comparison` 为 null 时省略对比各节。

### 1. 对象与口径

- 桥名、路线或分幅、对比年份、数据来源（系统查询或用户提供的文件）
- 计数单位是条。不要写全桥扣分合计
- `years[].truncated` 为 true 时写明：明细不完整，本次只有汇总
- `years[].empty` 为 true，且工具没有说桥不存在或全桥没有病害时，写「该年份无检测记录」

### 2. 结论

三到四句，每句带数字。

- 条数用 `years[].total`。两年时写 `comparison.totalDelta` 和 `comparison.totalDeltaPercent`（为 null 就不写百分比）
- 标度 ≥ 3 用 `years[].levelAtLeast3`
- 两年且 `comparison.rowMatch.narrative` 有值时，原样写入，并说明这不是评定标准
- 评定等级和得分来自 `get_bridge_evaluation`：写 `overall.systemLevel`、`overall.systemScore`。两年都查过且等级或得分不同时，写出两年的数。`evaluated` 为 false 时写 `message`

### 3. 标度

`years[].byLevel` 或 `comparison.byLevelDelta`。图用「标度分布」。`0` 写成未填写标度。

### 4. 构件

`years[].byComponent`。图用「构件病害条数」。

`comparison.componentType` 有值时，列出构件 × 病害类型的增减（`old`、`new`、`delta`）。没有这个字段就不要编一张逐类型的对比表。

### 5. 发展趋势

`years[].byTrend` 或 `comparison.byTrendDelta`。图用「发展趋势构成」。

### 6. 重点病害

标度 ≥ 3 的条数用 `years[].levelAtLeast3`。逐条清单只用 `years[].levelAtLeast3Items`；`levelAtLeast3ItemsOmitted` 大于 0 时说明还有多少条没列出。`truncated` 为 true 时只写条数。

两年且 `comparison.rowMatch.available` 为 true 时，按字段措辞：

| 字段 | 写法 |
|---|---|
| `onlyNew` | 今年多出 |
| `onlyOld` | 今年未再出现 |
| `levelUp` | 标度上升 |
| `levelDown` | 标度下降 |
| `unaligned` | 未能对齐（位置和描述都空，不能判断是不是同一条） |

对应清单在 `onlyNewItems`、`onlyOldItems`、`levelUpItems`、`levelDownItems`、`unalignedItems`。`rowMatch.available` 为 false 时写 `rowMatch.reason`，不要补一组逐条结论。

### 7. 建议

一两句，只针对上面已经出现的重点病害或条数变化。不要在没有逐条对齐时评价维修效果。
