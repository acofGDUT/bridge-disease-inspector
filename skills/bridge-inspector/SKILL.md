---
name: bridge-inspector
description: 查询 BuildingInspector 的桥梁病害和项目评定进度，并可补算未评定的桥。用户要求病害分析、画图、可视化、标度分布、同比、年度对比，或要根据查询结果、历史报告、表格出报告时，统计条数并出图。用户问今年或某个项目是否已提交、是否评定完成、未评定的桥，以及系统等级和得分时，先问项目名称；名称不清楚或是管理员账号时，先列出部门项目再查进度。普通账号按本部门查询，管理员可查看全部部门的项目。用户要求把未评定的桥补评、帮我算评定、补评定时，先列出已提交未评定的候选桥并请用户确认，再调用评定计算工具，最后用工具结果回报等级和得分。用户要求导出项目病害 Excel 时，可导出整个项目或指定的几座桥，并把下载链接交给用户。
agent_created: true
---

# 桥梁检测查询

先判断用户要哪一件事，只读对应说明。工具字段见 [references/mcp-api.md](references/mcp-api.md)。

## 病害报告

用户要病害分析、画图、标度分布、同比、年度对比，或根据查询结果、历史报告、表格出报告时，读 [references/disease-report.md](references/disease-report.md)。图型见 [references/chart-recipes.md](references/chart-recipes.md)。

## 项目进度

用户问今年或某个项目评完没有、哪些桥已提交、哪些未评定、评定等级和得分时，读 [references/project-progress.md](references/project-progress.md)。先问项目名称；不清楚时先列部门项目。普通账号按本部门查，管理员可查全部部门。不要逐座桥查评定。
用户要求把未评定的桥补评、帮我算评定、补评定时，同样读 [references/project-progress.md](references/project-progress.md) 的「补算未评定」。只对已提交且未评定的桥默认动手；计算前必须把候选桥列表复述给用户并得到确认。计算后用工具返回的等级和得分回报，不要口算；`evaluated` 仍为 false 时按 `message` 写原因。

## 导出病害 Excel

用户要求把项目或其中几座桥的病害导出成 Excel 时，按 [references/mcp-api.md](references/mcp-api.md) 的 `export_project_diseases_excel` 调用。把返回的下载链接交给用户，并写明有效期。
