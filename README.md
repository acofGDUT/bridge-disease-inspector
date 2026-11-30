# 桥梁病害智能检测系统（开源版）

面向公路桥梁定期检查的业务系统与 AI/MCP 接入层。按《公路桥梁技术状况评定标准》（JTG/T H21）建模，支持现场采集上传、报告生成、成因匹配，以及通过 MCP 对接智能体。

| 目录 | 说明 | 默认地址 |
|---|---|---|
| `BuildingInspector/` | 业务系统：桥梁、项目、病害、评定、报告、OAuth | http://127.0.0.1 |
| `Springai-Rag/` | Spring AI MCP 服务 | http://127.0.0.1:8081/mcp |

仓库里的数据库、MinIO、对象存储和地图密钥都是占位符，不指向任何现成环境。按下面的步骤在自己的机器上启动。

## 环境

- JDK 17
- Maven 3.8+
- Docker，以及 Docker Compose v2

业务系统在宿主机运行，MySQL、MinIO、Chroma 用 Docker 启动。这样配置里的 `127.0.0.1` 才能访问到容器端口。

## 1. 准备配置

```bash
cp .env.example .env
```

本地试用可以先不改 `.env`。对外部署前至少改掉这些值，并保证两个 Java 进程拿到同一组变量：

- `DB_PASSWORD`、`MINIO_SECRET_KEY`
- `BI_MCP_CLIENT_SECRET`、`BI_OAUTH_SIGNING_SECRET`、`BI_EXPORT_SIGNING_SECRET`
- `OPENAI_API_KEY`，以及实际使用的 `OPENAI_BASE_URL` 和模型名

加载变量：

```bash
set -a
source .env
set +a
```

`.env` 已被 git 忽略。空值不要留在文件里再 source，否则会把对应变量设成空字符串，盖掉程序里的默认值。本地试用可以直接不加载 `.env`，程序会使用和 Docker 相同的默认口令 `changeme`。

## 2. 启动 MySQL、MinIO、Chroma

```bash
cd BuildingInspector/docker
docker compose up -d
```

第一次启动会在空数据目录里导入：

1. `sql/bi_20250406.sql`：基础库和既有菜单、字典
2. 其后的安装包、公共数据包、MCP 令牌、桥梁地图菜单脚本
3. `docker/init/99-reset-admin-password.sql`：把 `admin` 的密码重置为 `changeme`

数据目录是 `BuildingInspector/docker/data/`。这个目录已忽略，不要提交。要重新初始化，先 `docker compose down`，删掉 `data/mysql/data`，再 `docker compose up -d`。

| 服务 | 地址 | 默认账号 |
|---|---|---|
| MySQL | `127.0.0.1:3306`，库名 `bi` | `root` / `changeme` |
| MinIO API | http://127.0.0.1:9000 | `minioadmin` / `changeme` |
| MinIO 控制台 | http://127.0.0.1:9001 | 同上 |
| Chroma | http://127.0.0.1:8000 | 无 |

业务系统启动时会自动创建 MinIO 桶 `public`。

`BuildingInspector/docker/contest-mysql-compose.yml` 把 MySQL 单独映射到 `127.0.0.1:3307`，只用在需要避开本机 3306 的时候。这时设置 `DB_PORT=3307`。它不会导入上面的 SQL。

## 3. 启动业务系统

端口 80 在 Linux 上通常需要 root。没有权限时先执行 `export SERVER_PORT=8080`，并把 `BI_BASE_URL` 改成 `http://127.0.0.1:8080`。

```bash
cd BuildingInspector
mvn -pl ruoyi-admin -am -DskipTests package
java -jar ruoyi-admin/target/ruoyi-admin.jar
```

浏览器打开 http://127.0.0.1 （或你改过的端口），使用 `admin` / `changeme` 登录。登录后立即在系统里修改管理员密码，并把 `BI_PASSWORD` 改成同一个新密码。

Druid 监控在 `/druid`，账号 `ruoyi`，密码由 `DRUID_CONSOLE_PASSWORD` 决定，默认 `changeme`。

## 4. 启动 MCP 服务

新开一个终端，加载同一份环境变量。`BI_PASSWORD` 必须是业务系统里 `BI_USERNAME`（默认 `admin`）的当前密码。

```bash
cd Springai-Rag
mvn -DskipTests package
java -jar target/BuildingInspector_Rag-1.0-SNAPSHOT.jar
```

不配置 `OPENAI_API_KEY` 时，依赖模型的功能无法调用。查询接口和 MCP 登录不依赖这个密钥。向量库地址是 `CHROMA_URL`，默认 `http://127.0.0.1:8000`。

## 5. 安装两个客户端技能

MCP 只提供工具。查询顺序、画图和单桥报告流程写在技能里，需要装到实际使用的智能体客户端：

| 目录 | 作用 |
|---|---|
| `skills/bridge-inspector/` | 查病害、项目进度、补评定、导出 Excel、出图 |
| `skills/bridge-single-report/` | 创建二级单桥检测报告并填写重点关注病害 |

Cursor 把这两个目录放到本机的 `~/.cursor/skills/`。WorkBuddy 放到 `~/.workbuddy/skills/`。不要改技能里的工具名；服务端工具签名变了，要同时改对应的 `references/mcp-api.md`。

## 6. 接入 MCP 客户端

1. 在业务系统登录后完成 OAuth 授权。MCP 地址是 `http://127.0.0.1:8081/mcp`。
2. 两个服务的 `BI_MCP_CLIENT_SECRET` 必须相同。
3. 对外提供时把 `BI_OAUTH_ISSUER`、`BI_MCP_PUBLIC_BASE_URL`、`BI_MCP_RESOURCE_URI` 改成实际的 https 地址。签发方要和业务系统对外地址一致，MCP 资源地址要和客户端连接的地址一致。

页面里的对话入口写在 `BuildingInspector/ruoyi-admin/src/main/resources/static/js/chat-agent-config.js`，默认访问当前主机的 `8081` 端口。改了 `RAG_SERVER_PORT` 就要同时改这个文件。

## 可选功能

- 桥梁地图：到高德开放平台申请 JS API 2.0 的 Key 和安全密钥，写入 `AMAP_JSAPI_KEY`、`AMAP_SECURITY_JS_CODE`。不填时地图页提示缺少密钥，其他页面不受影响。
- 平板大文件直传：自己准备兼容 S3 的桶，设置 `OSS_ENABLED=true`、`OSS_ENDPOINT`、`OSS_BUCKET`、`OSS_ACCESS_KEY_ID`、`OSS_ACCESS_KEY_SECRET`。默认关闭。
- 自己打包镜像：两个目录里的 `Dockerfile` 都基于已打好的 jar。容器里的 `127.0.0.1` 不是宿主机，进容器部署时要把 `DB_HOST`、`MINIO_ENDPOINT`、`CHROMA_URL`、`BI_BASE_URL` 改成实际服务地址。

`Springai-Rag/docker/docker-compose.yml` 不是默认入口。`BuildingInspector/.auto-deploy/` 只是一份华为云虚拟机示例，`terraform.tfvars.json` 里的 SSH 公钥和来源地址是占位符。状态文件不要提交。

## 配置位置

| 文件 | 作用 |
|---|---|
| `.env.example` | 全部环境变量说明 |
| `BuildingInspector/ruoyi-admin/src/main/resources/application.yml` | 端口、MinIO、可选对象存储、地图、MCP 密钥 |
| `BuildingInspector/ruoyi-admin/src/main/resources/application-druid.yml` | MySQL 连接 |
| `Springai-Rag/src/main/resources/application.yml` | 模型、Chroma、业务系统地址、MCP 客户端 |

## 许可证

见根目录 `LICENSE`。业务系统基于若依，其原说明仍在 `BuildingInspector/README.md`。
