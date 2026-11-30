---
name: bridge-single-report
description: 在 BuildingInspector 生成单桥检测报告。用户要新建、生成、创建单桥检测报告，或二级梁桥、二级拱桥报告时使用。覆盖选模板、创建报告、填写重点关注病害；不涉及一级梁桥、多桥、组合桥报告，不生成 Word 文档。
---

# 单桥检测报告

在 BuildingInspector 里创建单桥检测报告并填写重点关注病害。工具字段见 [references/mcp-api.md](references/mcp-api.md)。报告 id、项目 id、任务 id、模板 id、用户 id、病害 id 只来自工具返回，不要自己编。

## 流程

### 1. 确认报告名称、项目、桥梁

向用户确认三样：报告名称、项目名称、桥梁名称。

- 项目：用 `list_my_projects` 找 `projectId`。名称对不上或对上多个时，列出名称让用户选，不要自己挑。
- 桥：用 `list_project_tasks`（`projectId`）找 `taskId`。任务列表里没有该桥时，可用 `search_bridges` 查 `bridgeId`——创建工具会校验该桥在项目下唯一对应一个任务，不唯一时会报错要求改用 `taskId`。

### 2. 选报告模板

问用户要做哪一类报告模板：二级梁桥或二级拱桥。调 `list_report_templates`（可按 `bridgeKind` 过滤）拿候选；返回多个时列出让用户选。只用 `fillKind` 为 `fill_single_beam`（二级梁桥）或 `fill_single_arch`（二级拱桥）的模板。`fill_single_beam_level1` 不要选用，即使工具返回了也跳过。

### 3. 审核人和批准人

调 `resolve_report_users`（`projectId`）。部署方若设置了 `BI_DEFAULT_REVIEWER_LOGIN`，把它作为 `preferredLoginName` 传入。命中时返回的 `defaultReviewerId`、`defaultApproverId` 就是审核人和批准人（同一人）；未配置或未命中时两者为空，按 `message` 把 `users` 列出让用户选定，不要猜，也不要使用写死的登录名。

### 4. 创建报告

调用 `create_single_bridge_report` 之前，把报告名称、项目、桥梁（任务）、模板、审核人、批准人逐项复述给用户，得到明确确认后才调用。

创建成功返回 `reportId`、`fillPath`、`fillTitle`。把 `fillPath` 给用户，并说明需要在 BuildingInspector 网页打开该路径继续填报。不要声称已经生成 Word——Word 由网页端填报完成后生成。

### 5. 填写重点关注病害

用户要填重点关注病害时：

1. `list_focus_disease_candidates`（`reportId`，可选 `minLevel`）列出候选病害，带 `diseaseId`、构件、类型、标度、位置、描述，展示给用户挑选。
2. 用户确认后调 `set_report_focus_diseases`（`reportId`，`diseaseIds`）。调用前复述选中的病害并得到明确确认。
3. 写入与网页填报页 4.1.6 同一存储字段，网页打开填报页能看到已选。注意网页粒度是构件+病害类型：选中一条病害会勾选其构件的对应病害类型组合，`selectionCount` 可能与病害条数不同。

## 不做

- 一级梁桥模板（`fill_single_beam_level1`）
- 多桥 / 组合桥 / 测试模板报告
- 生成或下载 Word 文档
- 封面图、碳化、结论等其它填报字段的写入

写操作需要 `bridge:write` 授权。工具返回没有写权限时，让用户在 AI 客户端撤销授权后重新连接。