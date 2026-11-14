# 桥梁病害智能检测系统（开源版）

面向公路桥梁定期检查的业务系统与 AI/MCP 接入层。按《公路桥梁技术状况评定标准》（JTG/T H21）建模，支持现场采集上传、报告生成、成因匹配，以及通过 MCP 对接码道等智能体。

本仓库为**无历史**开源快照，由以下两个工程组成：

| 目录 | 说明 |
|---|---|
| `BuildingInspector/` | 业务系统（桥梁、项目、病害、评定、报告、OAuth） |
| `Springai-Rag/` | Spring AI MCP 服务（工具、技能对接、成因匹配调用） |

## 快速说明

1. 先启动并配置 `BuildingInspector`（数据库、对象存储等）。
2. 再启动 `Springai-Rag`，配置其指向 BuildingInspector 的地址与 MCP OAuth 密钥。
3. 在码道 / Cursor 等客户端中配置 MCP 地址并完成授权。

各子目录内仍保留原有 README / 文档时，以子目录说明为准。

## 配置与安全

正式环境请用环境变量覆盖密钥，**不要把真实密钥提交进仓库**：

- `DB_PASSWORD`：数据库密码
- `OSS_ACCESS_KEY_ID` / `OSS_ACCESS_KEY_SECRET`：对象存储
- `BI_MCP_CLIENT_SECRET` / `BI_OAUTH_SIGNING_SECRET`：MCP OAuth
- `OPENAI_API_KEY`（或你们实际使用的模型密钥）

仓库中的默认值仅供本地开发占位。

## 许可证

见根目录 `LICENSE`。若子模块另有声明，以其为准。
