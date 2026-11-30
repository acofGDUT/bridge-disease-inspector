# 项目进度

问今年或某个项目评完没有、哪些桥已提交、哪些未评定、评定等级和得分时，只调 `list_project_progress`。不要逐座桥调 `get_bridge_evaluation` 来拼这张表，也不要用 `list_my_projects` 代替。字段见 [mcp-api.md](mcp-api.md)。

## 取数

- 先 `whoami`。未登录时让用户完成授权，不要连续重试。
- 用户还没说出项目名称时，先问是哪个项目。名称含糊或用户用的是管理员账号时，先调 `list_department_projects`（可传 `projectName`、`departmentName`、`year`）把项目列出来让用户选，再用选中的 `projectId` 查进度。
- 得到名称后调用 `list_project_progress`，把名称传给 `projectName`。用户指定了年份就传 `year`，没指定就不传，由工具按今年查询。普通账号只查本部门及直接上级部门的项目；管理员账号可查全部项目。
- 返回 `chooseProject` 为 true 时，把 `projects` 里的项目名称列出来让用户选。选定后只用 `projectId` 再查一次。同名或对不上时不要自己挑。
- 数量只用每个项目的 `summary`。不要把 `bridges` 再加总一遍。

## 写法

已评完（`summary.complete` 为 true）的项目只写桥的总数、已评定数，以及 `summary.byLevel` 里各等级的座数。

没评完的项目先写 `summary` 的总数、已提交、未提交、已评定、未评定。然后把 `evaluated` 为 false 的桥分成两组：

- `submitted` 为 true：已提交，尚未评定
- `submitted` 为 false：未提交。写成还没上传检测数据

已评定的桥写 `systemLevel` 和 `systemScore`。这两项不在就是还没有评定，不要写成 0。`byLevel` 是各系统等级的座数。

## 补算未评定

用户说没评完、把未评定的评一下、帮我算评定、补评定时，在项目进度之后做这一步。

### 先判断能不能算

- `summary.complete` 为 true：只汇报结果，不要调用计算工具。
- `submitted` 为 true 且 `evaluated` 为 false：可评定候选。
- `submitted` 为 false：还没上传检测数据，默认不计算。先说明原因；用户点名要算某座未提交的桥时，再警告一次并请用户明确确认。

### 计算前必须确认

把候选桥逐座列出来，写清桥名、`taskId`、`bridgeId`，请用户选择全部候选或指定若干座。用户没有明确确认之前不要调用计算工具；只回复「都算了吧」算确认，没有回答就不算。

### 调用

- 单座：`calculate_bridge_evaluation`，参数 `taskId`，建议同时传 `bridgeId` 做归属校验。逐座串行调用，不要一次性并发打爆服务；单座超时或失败时先转告原因，再决定是否继续下一座。
- 批量：`calculate_project_evaluations`，参数 `projectId`，可传 `taskIds` 或 `bridgeIds` 限定用户确认过的范围，`onlySubmitted` 默认 true。批量接口内部串行执行，单座失败不阻断其它桥。
- 不要自己拼 `rootObjectId`。工具会由任务解析桥幅和结构根节点，并在结构树状态不是 3 时先修正权重、锁定结构树。
- 工具返回中文错误（没有 `bridge:write` 授权、没有评定权限、桥不是叶子桥、结构树未初始化、权重数据不完整等）时，原样转告用户，不要换桥硬算或重复重试。

### 计算后

- 单座计算后，用返回的 `overall.systemLevel`、`overall.systemScore` 写等级和得分；再用该行 `bridgeId` 和项目 `year` 调 `get_bridge_evaluation` 读取上部结构、下部结构、桥面系的等级和得分。
- 批量计算后，先按 `successes`、`failures`、`skippedEvaluated`、`skippedUnsubmitted` 汇报成功几座、失败几座和中文原因，再调 `list_project_progress` 刷新 `summary.complete` 和 `byLevel`。
- 等级和得分只用工具返回值，不要口算，不要补 0，不要用档案上的技术状况等级代替。
- 某座返回 `evaluated` 仍为 false 时，按返回的 `message` 写原因，不要写成 0 分，也不要说已经评定完成。
- 最后回答项目是否已经评完、还剩哪些桥没评。

## 接着查一座桥

用户要某座桥的部位分数、构件分数或病害明细时，用该行的 `bridgeId` 和项目的 `year`：

- 部位和构件分数：`get_bridge_evaluation`
- 病害明细：`query_diseases`
- 档案或结构组成：`get_bridge_profile`、`get_structure_tree`

要出病害报告或图时，改按 [disease-report.md](disease-report.md) 做。
