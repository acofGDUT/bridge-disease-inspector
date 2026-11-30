# BuildingInspector MCP

协议里的工具名如下。客户端可能加前缀（例如 WorkBuddy 的 `mcp__building-inspector__`），按功能对应即可。

| 工具 | 作用 | 参数 |
|---|---|---|
| `whoami` | 当前用户和授权到期时间 | 无 |
| `switch_account` | 撤销本次授权 | 无。撤销后不要立刻重试，先让用户重新登录 |
| `search_bridges` | 按名称模糊找桥 | `keyword`。用 `isLeaf: true` 的桥做统计 |
| `get_bridge_profile` | 桥梁档案。卡片上的技术状况等级不是本次检测的评定得分。还没建档时返回「该桥梁尚未建立档案」，告诉用户这座桥还没有档案，不要说接口失败 | `bridgeId` |
| `get_structure_tree` | 上部 / 下部 / 桥面系、结构分解权重、构件数量。没有部位得分和构件分数 | `bridgeId` |
| `get_bridge_evaluation` | 评分数据的标准查询。已保存的系统等级和得分，上部 / 下部 / 桥面系，各部位等级、得分、权重、构件数量，以及有病害构件的分数 | `bridgeId`，可选 `year`。`evaluated` 为 false 表示还没计算。父桥要改用分幅 id |
| `list_my_projects` | 当前用户参与的项目 | 无 |
| `list_department_projects` | 部门项目列表，不含每座桥的进度 | 可选 `year`、`projectName`、`departmentName`。管理员看全部部门；其他用户只看本部门及直接上级 |
| `list_project_tasks` | 项目下的检测任务 | `projectId` |
| `list_project_progress` | 一个项目的进度：是否已提交、是否已评定、系统等级和得分 | `projectName` 或 `projectId`。可选 `year`。没说年份按今年。管理员可查全部项目 |
| `query_diseases` | 病害汇总和明细 | `bridgeId`，`year`，可选 `minLevel`、`componentKeyword`、`limit`、`summaryOnly` |
| `calculate_bridge_evaluation` | 计算一座桥的技术状况评定（写操作）。服务端按网页评定流程由任务解析根节点，必要时先修正权重并锁定 | `taskId`。可选 `bridgeId` 校验任务归属。用户确认后才能调用 |
| `calculate_project_evaluations` | 批量补算项目下未评定的桥（写操作）。单座失败不阻断其它桥 | `projectId`。可选 `taskIds`、`bridgeIds`、`onlySubmitted`（默认 true）。用户确认后才能调用 |
| `list_report_templates` | 二级单桥报告模板（二级梁桥/二级拱桥）。不用一级梁桥 `fill_single_beam_level1` | 可选 `bridgeKind` |
| `resolve_report_users` | 项目下可选审核人/批准人。只有传入 `preferredLoginName` 或服务端配置了默认登录名时才给默认 id | `projectId`，可选 `preferredLoginName` |
| `create_single_bridge_report` | 创建单桥检测报告（写操作），返回填报入口 fillPath，不生成 Word | `name`、`projectId`、`reportTemplateId`、`reviewerId`、`approverId`，`taskId`/`bridgeId` 二选一 |
| `get_report` | 报告基本信息和已保存的重点病害选择 | `reportId` |
| `list_focus_disease_candidates` | 单桥报告可选重点关注病害明细 | `reportId`，可选 `minLevel` |
| `set_report_focus_diseases` | 写入重点关注病害（写操作），与网页填报页 4.1.6 同一字段 | `reportId`、`diseaseIds` |
| `export_project_diseases_excel` | 把项目病害导出为一个 Excel，返回限时下载链接 | `projectId`。可选 `bridgeIds`，不传则导出该项目全部任务 |

生成单桥检测报告的完整流程见 bridge-single-report 技能。

## list_department_projects

只列项目，不列每座桥的提交和评定。名称是包含匹配。不传 `year` 时不限年份。

| 字段 | 含义 |
|---|---|
| `scope` | `all` 表示管理员看的全部部门；`department` 表示已按部门收窄 |
| `projects[].projectId`、`projectName`、`year` | 选定后把 `projectId` 传给 `list_project_progress` |
| `projects[].deptName` | 承担单位 |
| `projects[].ownerDeptName` | 所属单位 |
| `message` | 管理员未指定部门时会说明当前返回的是全部部门 |

管理员可用 `departmentName` 只看某一个部门，例如「检测」。其他用户不传部门时看本部门及直接上级；传入的部门名称必须能对上这两个部门之一。

## list_project_progress

项目进度只读这个工具。先有项目名称，或已从 `list_department_projects` 得到 `projectId`。普通账号按部门业务查询：承担单位或所属单位是用户所在部门，或是该部门的直接上级。管理员账号不受所属部门限制。不传年份时查今年。

`chooseProject` 为 true 时表示名称对上了多个项目，只列出名称让用户选，选定后带 `projectId` 再查。不要自己挑。

每个项目有 `summary` 和 `bridges`。数量以 `summary` 为准。

| 字段 | 含义 |
|---|---|
| `summary.total` | 桥的数量 |
| `summary.submitted`、`summary.unsubmitted` | 已提交、未提交 |
| `summary.evaluated`、`summary.unevaluated` | 已评定、未评定 |
| `summary.submittedUnevaluated` | 已提交但还没评定 |
| `summary.unsubmittedUnevaluated` | 未提交且未评定 |
| `summary.complete` | 每座桥都已评定时为 true |
| `summary.byLevel` | 各系统等级的座数 |
| `bridges[].submitted` | true 表示检测数据已上传 |
| `bridges[].evaluated` | true 表示已有保存的评定 |
| `bridges[].systemLevel`、`bridges[].systemScore` | 已评定时的系统等级和得分。不在就是还没评定 |
| `bridges[].bridgeId`、`taskId`、项目的 `year` | 继续查单桥时用 `bridgeId` 和 `year` |

## get_bridge_evaluation

评定等级、系统得分、部位得分、构件分数只读这个工具，和病害查询使用同一座叶子桥、同一年。

`evaluated` 为 false 时没有 `overall` 和 `structures`，按 `message` 写原因，不要写成 0 分。为 true 时：

| 字段 | 含义 |
|---|---|
| `year` | 这次评定所属的检测年 |
| `evaluatedAt` | 评定保存时间，`yyyy-MM-dd HH:mm` |
| `overall.systemLevel`、`overall.systemScore` | 系统评定等级和得分。页面上的总体等级和得分用这两个 |
| `overall.level` | 人工评定等级。字段不在就是没填 |
| `structures[]` | 固定有上部结构、下部结构、桥面系。父级不是这三类的部位放在名为「其他」的一组 |
| `structures[].level`、`structures[].score` | 该结构的评定等级和得分。「其他」没有这两项 |
| `parts[]` | 部位。`level`、`score`、`weight`、`componentCount` |
| `parts[].componentScores` | 有病害且参与评定的构件，`code` 是构件编号，`score` 是构件得分。没有病害的构件不在列表里 |

## calculate_bridge_evaluation

写操作。只对 `list_project_progress` 里 `submitted` 为 true 且 `evaluated` 为 false 的桥使用，调用前先把桥名、`taskId` 复述给用户确认。

参数：`taskId` 必填；`bridgeId` 可选，只用于校验任务归属。不要自己传 `rootObjectId`。

服务端会由任务解析桥幅和结构根节点。结构树状态不是 3 时，先修正构件数量和权重，再锁定，然后计算评定，和网页任务页的「评定」按钮一致。

返回：

| 字段 | 含义 |
|---|---|
| `taskId`、`bridgeId`、`bridgeName` | 任务、桥幅和桥名 |
| `year` | 项目检测年 |
| `evaluated` | 是否已算出系统等级和得分 |
| `overall.systemLevel`、`overall.systemScore` | 系统等级和得分。`evaluated` 为 false 时可能没有 |
| `message` | 中文结果说明。`evaluated` 仍为 false 时按它写原因，不要写成 0 分 |
| `structureAdjusted` | 只在本次修正并锁定了结构树时出现 |

失败时工具直接返回中文错误：没有 `bridge:write` 授权、没有 `biz:evaluation:calculate` 权限、桥不是叶子桥、结构树未初始化、权重数据不完整等。原样转告用户，不要重试或换桥硬算。

## calculate_project_evaluations

写操作。只处理项目下还没有保存评定记录的桥。参数：

- `projectId` 必填
- `taskIds`、`bridgeIds` 可选，用来限定用户确认过的范围
- `onlySubmitted` 默认 true，跳过未提交检测数据的桥

单座失败不阻断其它桥，内部串行执行。返回：

| 字段 | 含义 |
|---|---|
| `successes[]` | 成功的桥，字段同 `calculate_bridge_evaluation` |
| `failures[]` | 失败的桥，含 `taskId`、`bridgeId`、`bridgeName`、`message` |
| `skippedEvaluated[]` | 已经评过、跳过的桥 |
| `skippedUnsubmitted[]` | 未提交、按 `onlySubmitted` 跳过的桥 |
| `summary.success`、`failure`、`skippedEvaluated`、`skippedUnsubmitted` | 数量汇总 |
| `message` | 中文汇总 |

批量后仍要调 `list_project_progress` 刷新 `complete` 和 `byLevel`。

## 写权限

评定计算需要授权包含 `bridge:write`。授权页和手动连接页会说明写权限。没有写权限时计算工具返回「当前授权只有查询权限」的错误；即使有 scope，后端仍会校验网页端的 `biz:evaluation:calculate`，结构树需要修正时还需要 `biz:object:edit`。

## query_diseases

返回 `{bridgeId, year?, summaryOnly?, summary, diseases[], message?, bridgeYears?}`。`message` 为「未找到指定的桥梁」时没有 `summary`。

`year` 是病害所属项目的年份，不是病害自己的日期。`summary.byYear` 只统计有项目年份的条数，`summary.unknownYear` 是没有项目年份的条数，不要把它们算进任何一年。

`message` 为「这座桥没有病害记录」时，桥存在，只是没有病害。`message` 为「未找到指定的桥梁」时不要说成全桥 0 条。传了 `year` 得到 0 条时读 `message` 和 `bridgeYears`，不要把其他年份或未知年份说成这一年是 0。

`summaryOnly` 为 true 时只要条数和分布：`diseases` 为空，`summary.returned` 为 0，`summary` 仍覆盖全部命中记录。这时不要因为 `total` 大于 `returned` 再查明细。要清单、逐条对比或出图时不要传 `summaryOnly`。

`summary` 在截断明细之前就算完，不受 `limit` 影响：

- `total`：命中条数
- `returned`：本次明细条数。`summaryOnly` 为 true 时是 0
- `byLevel`、`byDevelopmentTrend`、`byComponent`、`byYear`
- `unknownYear`：没有项目年份的条数

`diseases[]` 字段：

| 字段 | 含义 |
|---|---|
| `diseaseId` | 这一条记录的主键。下一年检测是另一批记录，不能用来跨年对齐 |
| `year` | 项目年份。没有时为 null |
| `component` | 构件名称 |
| `position` | 位置描述。没有单独的构件编号字段 |
| `type` | 病害类型 |
| `level` | 标度。`0` 表示未填写，不是一个病害等级 |
| `maxScale` | 该类型最高标度 |
| `deductPoints` | 有值才是表 4.1.1 算出的单条扣分。字段不在就不要补 0 |
| `quantity` | 该条病害自带的数量，不参与本技能的条数统计 |
| `description` | 描述。幅别常写在描述里：`L-` 左幅，`R-` 右幅 |
| `developmentTrend` | 稳定、发展、新增、已维修、部分维修、未找到。空值按「未填写」 |
| `nature` | 多为「非结构病害」或「结构病害」 |
| `imageCount`、`images` | 图片。用户没要看图时不要展开 |

默认 `limit` 是 100，需要全量明细时设为 `summary.total`。没有 200 的上限，也不要写死 600。

## export_project_diseases_excel

用户要求导出项目病害 Excel 时调用。`projectId` 必填。只要全部任务时不传 `bridgeIds`。用户点名一部分桥时，先用 `list_project_tasks` 核对 `bridgeId`，再传入。有桥不在该项目中时不会生成文件，按错误说明告诉用户，不要改去其他项目导出。

返回 `downloadUrl`。把链接以可点击形式交给用户，并写明有效期。

账号要有病害导出权限。项目成员可以导出。项目的承担单位或所属单位是本人部门或直接上级部门时也可以。管理员可以导出全部项目。

## 交给脚本的 JSON

`analyze_diseases.py` 接受上述返回，也接受只有 `diseases` 数组的文件。从报告或表格映射时使用同一批字段名；可以没有 `summary`，此时脚本按明细条数计算，并在结果里把 `totalSource` 标成 `diseases`。
