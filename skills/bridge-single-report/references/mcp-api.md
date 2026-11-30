# 单桥检测报告 MCP 工具

协议里的工具名如下。客户端可能加前缀（例如 WorkBuddy 的 `mcp__building-inspector__`），按功能对应即可。只读查询工具（桥梁、病害、评定、进度）见 bridge-inspector 技能的 mcp-api.md。

| 工具 | 作用 | 参数 |
|---|---|---|
| `list_report_templates` | 列出二级单桥报告模板（二级梁桥 / 二级拱桥） | 可选 `bridgeKind`（beam/arch） |
| `resolve_report_users` | 解析项目下可选审核人/批准人 | `projectId`，可选 `preferredLoginName`。不填时使用部署配置，未配置则没有默认审核人 |
| `create_single_bridge_report` | 创建单桥检测报告（写） | `name`、`projectId`、`reportTemplateId`、`reviewerId`、`approverId`；`taskId` 或 `bridgeId` 二选一 |
| `get_report` | 读取报告基本信息和已保存的重点病害 | `reportId` |
| `list_focus_disease_candidates` | 列出可选重点关注病害 | `reportId`，可选 `minLevel` |
| `set_report_focus_diseases` | 写入重点关注病害（写） | `reportId`、`diseaseIds` |

写工具需要 `bridge:write` 授权；没有时返回中文错误，原样转告用户，不要重试。

## list_report_templates

返回 `templates[]`，每项：

| 字段 | 含义 |
|---|---|
| `templateId` | 模板 id，创建报告时用 |
| `name` | 模板名称 |
| `bridgeKind` | beam 梁桥 / arch 拱桥（从模板名解析，不是桥档案字段） |
| `level` | 模板类别。本技能只用 2（二级报告模板） |
| `fillKind` | 填报页类型：只用 `fill_single_beam`（二级梁桥）或 `fill_single_arch`（二级拱桥）。`fill_single_beam_level1` 跳过 |

只选用这两类。返回里若出现一级梁桥模板，不要拿去创建报告。

## resolve_report_users

| 字段 | 含义 |
|---|---|
| `users[]` | 项目下可选用户：`userId`、`loginName`、`userName` |
| `defaultReviewerId`、`defaultApproverId` | 命中 `preferredLoginName` 时的默认审核人/批准人 id；未命中为 null |
| `message` | 未命中时的说明，此时必须让用户从 `users` 中选定 |

## create_single_bridge_report

服务端校验：模板须为状态正常的单桥模板；本技能只提交二级梁桥或二级拱桥。任务属于项目；单桥只允许一个任务（用 `bridgeId` 时该桥在项目下必须唯一对应一个任务）；审核人/批准人必须是项目下用户；当前用户需有网页端 biz:report:add 权限。行为与网页新建报告一致（含报告数据初始化），不触发 Word 生成。

返回：

| 字段 | 含义 |
|---|---|
| `reportId` | 报告 id |
| `name`、`status` | 名称；status=0 未生成 |
| `templateName`、`fillPath`、`fillTitle` | 模板名与网页填报入口（fillPath 不含域名前缀） |
| `taskId`、`bridgeId`、`bridgeName` | 关联任务和桥 |
| `projectId`、`projectName`、`year` | 项目和检测年份 |

## get_report

返回创建时的全部字段，外加 `reviewer`、`approver`（登录名）、`templateLevel`（本技能创建的报告为 2）和已保存的重点病害：

| 字段 | 含义 |
|---|---|
| `focusDiseases[]` | 已保存选择：`componentId` + `diseaseTypeIds`。字段不在表示还没填 |
| `focusDiseasesRaw` | 存储的原始 JSON（网页填报页 4.1.6 同一字段） |

## list_focus_disease_candidates

返回 `total` 和 `diseases[]`。每条：`diseaseId`、`componentId`、`diseaseTypeId`、`component`、`type`、`level`、`position`、`description`、`year`。口径与网页填报页 4.1.6 的病害选择器一致。

## set_report_focus_diseases

把选中的病害记录按网页存储粒度（构件+病害类型组合）写入填报字段。返回：

| 字段 | 含义 |
|---|---|
| `savedDiseaseCount` | 选中的病害条数 |
| `selectionCount` | 写入的构件+类型组合数（可能小于条数） |
| `componentCount` | 涉及构件数 |
| `summary` | 前几条的中文摘要 |
| `value` | 写入的 JSON 原文 |