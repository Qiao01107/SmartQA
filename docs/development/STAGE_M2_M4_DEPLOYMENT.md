# SmartQA 部署与配置说明（M1–M4）

- 分支：`qt`
- 适用版本：Spring Boot 3.5.16 / Java 21 / Maven 3.9.16 / MySQL 8.0.46 / Neo4j 5.26 / Vue 3 + Vite
- 本文只描述**当前已实现**的部署形态：本地与单机服务器部署，不含容器化应用镜像与集群方案

## 一、组件与端口

| 组件 | 端口 | 说明 |
|---|---|---|
| 后端（Spring Boot） | `8081` | `server.port: 8081`，jar 内固定，`start-backend.bat` 会清除外部注入的 `SERVER__PORT` |
| 前端 dev server（Vite） | `8080` | `/api` 前缀代理到 `127.0.0.1:8081` 并剥离前缀 |
| MySQL | `3306` | 库名 `smartques`，字符集 `utf8mb4` |
| Neo4j | `7687`（Bolt）/ `7474`（HTTP） | 由 `docker-compose.yml` 提供 |
| 小程序 | — | 直连 `http://<host>:8081`，不带 `/api` 前缀 |

## 二、环境变量

所有敏感配置**只从环境变量读取**，仓库内不出现真实值。
本地开发把这些变量写在项目根目录 `.env`（已在 `.gitignore` 中），
`start-backend.bat` 会逐行加载；Linux/macOS 用 `set -a; . ./.env; set +a`。

### 2.1 必填

| 变量 | 说明 |
|---|---|
| `DB_PASSWORD` | MySQL 密码。`DB_USER` 可选，默认 `root` |
| `JWT_SECRET` | HS256 签名密钥，**至少 32 字节**。未配置时进程生成一次性随机密钥并告警，重启后所有令牌立即失效，**交付/部署环境必须显式配置** |
| `NEO4J_PASSWORD` | Neo4j 密码。未配置时 `Neo4jConfig` 直接启动失败（明确报错，不尝试任何旧默认密码） |

### 2.2 可选

| 变量 | 默认值 | 说明 |
|---|---|---|
| `NEO4J_URI` | `bolt://127.0.0.1:7687` | Bolt 地址 |
| `NEO4J_USER` | `neo4j` | 用户名 |
| `JWT_TTL_MINUTES` | `30` | 令牌有效期，上限 120 |
| `CORS_ALLOWED_ORIGINS` | `http://127.0.0.1:8080,http://localhost:8080` | 逗号分隔；生产环境必须改为实际前端域名 |
| `SMARTQA_IMPORT_DIR` | `import-data` | `POST /import_data` 允许读取的目录，越界路径被拒绝 |
| `SMARTQA_IMPORT_MAX_BYTES` | `5242880`（5 MB） | 单文件上限 |

### 2.3 模型相关（默认关闭；M5 起支持真实阿里云适配器）

| 变量 | 默认值 | 说明 |
|---|---|---|
| `LLM_ENABLED` | `false` | 是否启用模型生成 |
| `LLM_ADAPTER` | `disabled` | `disabled` / `mock` / `aliyun`（M5 新增真实适配器） |
| `LLM_PROTOCOL` | `openai-compatible` | 真实适配器协议；目前只实现 `openai-compatible` |
| `LLM_BASE_URL` | 空 | 真实适配器服务地址（`.../compatible-mode/v1`，不要带 `/chat/completions`） |
| `LLM_MODEL` | 空 | 模型名称（部署环境注入，代码中不写死） |
| `LLM_API_KEY` | 空 | 只允许环境变量注入；**不入库、不回显、不进日志** |
| `LLM_CONNECT_TIMEOUT_MS` | `3000` | 连接超时 |
| `LLM_READ_TIMEOUT_MS` | `15000` | 读取超时 |
| `LLM_CALL_BUDGET_MS` | `20000` | 单轮总耗时预算（含重试） |
| `LLM_MAX_RETRIES` | `1` | 可重试故障的最大重试次数，代码内硬上限也是 1 |

> **真实适配器是「配置齐全才装配」**：`LLM_ADAPTER=aliyun` 但缺 `BASE_URL`/`MODEL`/`API_KEY`
> 任意一项时，装配层会 fail-closed 到 `disabled`（日志会列出缺哪项），不发起任何真实请求。
> 详细配置与冒烟步骤见 `STAGE_M5_CONFIG_EXAMPLE.md`。
>
> `LLM_ENABLED=false` 时系统仍可完整工作：有标准答案走 `DIRECT`，有证据但无直答返回 `LLM_DISABLED`，
> 无证据返回 `INSUFFICIENT`。

## 三、数据库准备

```bash
# 1) 备份（必须）
mysqldump -uroot -p --single-transaction --routines --triggers \
  --default-character-set=utf8mb4 smartques \
  > database/backup/smartques-$(date +%Y%m%d-%H%M%S).sql

# 2) 只读预检
mysql -uroot -p smartques < database/precheck-qa-session-and-reliability.sql

# 3) 增量迁移（新增 4 张表，不 DROP / 不 ALTER 既有表）
mysql -uroot -p smartques < database/migration-qa-session-and-reliability.sql
```

详细表结构、核对 SQL 与回退方案见 `docs/development/STAGE_M2_M4_MIGRATION.md`。

> **不要执行** `database/数据库.sql`：其中包含 `DROP TABLE`，会清空既有数据。

## 四、Neo4j 准备

```bash
docker compose up -d          # 使用 docker-compose.yml
# 首次启动时 NEO4J_AUTH 生效；必须与 .env 中的 NEO4J_PASSWORD 一致
```

图谱数据导入使用 `database/dev-test-graph.cypher`（开发/测试用）。
生产图谱由管理端维护，**本阶段不重建知识图谱**。

## 五、构建与启动

### 5.1 后端

```bash
cd backend
mvn clean package -DskipTests     # 产出 target/springboot-0.0.1-SNAPSHOT.jar
```

启动方式二选一：

```bash
# 方式 A：脚本（Windows，自动加载 .env，强制 8081 端口）
start-backend.bat

# 方式 B：手工
set -a; . ./.env; set +a
java -jar backend/target/springboot-0.0.1-SNAPSHOT.jar --server.port=8081
```

### 5.2 前端

```bash
cd web
npm ci                # 或 npm install
npm run build         # 产出 web/dist（base: './'，相对路径，可直接静态托管）
npm run dev           # 本地开发，127.0.0.1:8080，/api 代理到 8081
```

`web/dist` 可放到任意静态服务器；由于 `base: './'` 与 `assetsDir: 'static'`，
不要求部署在域名根路径。

### 5.3 小程序

在 `miniprogram` 中把请求基地址改为实际后端地址（不带 `/api` 前缀），
并确保该域名已在小程序后台配置为合法请求域名（生产环境必须 HTTPS）。

## 六、健康检查与冒烟

```bash
# 1) 进程存活
curl -s -o /dev/null -w "%{http_code}\n" http://127.0.0.1:8081/qa/ask   # 期望 401

# 2) 认证后单轮问答
curl -s -X POST http://127.0.0.1:8081/qa/ask \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"question":"计算机由什么组成"}'

# 3) 会话创建
curl -s -X POST http://127.0.0.1:8081/qa/session \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -d '{}'
```

预期：`/qa/ask` 未认证返回 `401`；认证后 FAQ 命中返回
`status=SUCCESS`、`answerMode=DIRECT`、`evidence[0].sourceId` 为真实主键。

## 七、测试执行

```bash
cd backend
set -a; . ../.env; set +a     # 需要 NEO4J_PASSWORD 等，否则上下文启动失败

mvn test                      # 全量：211 项，0 失败 0 错误，11 跳过
mvn package                   # 打包
```

跳过项说明（**跳过不等于通过**）：

| 跳过项 | 数量 | 原因 |
|---|---|---|
| `ApiSecurityIntegrationTest` | 9 | 需要后端进程已在 8081 运行 |
| `RagRecallEvaluationTest` | 1 | 需显式设置 `SMARTQA_RAG_EVAL=true` 才执行真实库召回评估 |
| `ImportPathGuardTest` | 1 | 依赖符号链接能力的平台假设 |

开启真实召回评估：

```bash
SMARTQA_RAG_EVAL=true mvn test -Dtest=RagRecallEvaluationTest
```

开启真实 Neo4j 图谱证据测试：

```bash
NEO4J_PASSWORD=<值> mvn test -Dtest=GraphEvidenceRealNeo4jTest
```

## 八、常见问题

| 现象 | 原因 | 处理 |
|---|---|---|
| 启动报「Neo4j 连接未配置」 | 未设置 `NEO4J_PASSWORD` | 配置环境变量；这是刻意设计，不回落默认密码 |
| 所有接口 403 | 新端点未登记到 `SecurityConfig` 白名单 | 在对应角色数组补充路径；`anyRequest().denyAll()` 是默认拒绝策略 |
| 重启后所有令牌失效 | 未配置 `JWT_SECRET`，使用了一次性随机密钥 | 显式配置 `JWT_SECRET`（≥32 字节） |
| 前端请求 404 | 直连 8081 时带了 `/api` 前缀 | 后端路径不带 `/api`；前缀只由 Vite dev proxy 剥离 |
| `mvn test` 上下文启动失败 | 未加载 `.env` | 先 `set -a; . ./.env; set +a` |
| 召回评估 0 命中 | 图谱/FAQ 测试数据未导入 | 导入 `database/dev-test-data.sql` 与 `dev-test-graph.cypher` |

## 九、生产部署注意事项

1. **必须显式配置** `JWT_SECRET`、`DB_PASSWORD`、`NEO4J_PASSWORD`、`CORS_ALLOWED_ORIGINS`。
2. 后端不要直接暴露在公网；建议前置 Nginx 并只开放 443。
3. `llm.enabled=false` 仍是安全默认值；M5 起已提供真实阿里云适配器，
   启用前请按第十节完成配置并做冒烟验证，不要在没有 Key 的情况下把 `adapter` 改成 `aliyun`。
4. 日志中不出现 API Key / JWT / 完整对话，`SessionService.mask()` 只保留身份前 3 后 2 位。
5. 4 张新表无自动清理策略，需运维侧制定归档计划（当前未实现）。
6. 备份策略至少覆盖 `qa_session` / `qa_message` / `answer_evidence`：它们是审计数据，
   外键为 `RESTRICT`，误删父行会被数据库拒绝。

## 十、M5 追加：接入阿里云百炼（真实模型）

### 10.1 前置条件

1. 已在阿里云百炼开通模型，拿到 **API Key**（只在本地保存）；
2. 确认服务地址（OpenAI 兼容模式的 base，通常形如 `https://<host>/compatible-mode/v1`）；
3. 本机后端端口可访问，数据库与 Neo4j 已就绪（否则启动会 fail-fast）。

### 10.2 最小配置（不改代码）

```bash
export LLM_ENABLED=true
export LLM_ADAPTER=aliyun
export LLM_PROTOCOL=openai-compatible
export LLM_BASE_URL="https://<host>/compatible-mode/v1"
export LLM_MODEL="<model-name>"
export LLM_API_KEY="<your-key>"
```

更完整的示例（含 Windows 命令行写法、`.env` 写法和排错表）见
`docs/development/STAGE_M5_CONFIG_EXAMPLE.md`。

### 10.3 启动与确认

```bash
# 1) 启动后端，检查装配日志（日志不含密钥正文）
grep "已装配阿里云真实适配器" <后端日志>

# 2) 冒烟：必须带小程序用户令牌
curl -s -X POST http://127.0.0.1:8081/qa/ask \
  -H "Authorization: Bearer $SMARTQA_WECHAT_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"question":"什么是软件工程"}' | jq '{status,modelMode,resultType,errorCode}'
```

期望 `modelMode=REAL`。若为 `MOCK`，说明 `LLM_ADAPTER` 还是 `mock`；
若为 `DISABLED` / `LLM_DISABLED`，看启动日志里「配置不完整」那一行缺哪项。

### 10.4 回滚

| 目标 | 操作 |
|---|---|
| 立刻停止真实调用 | `LLM_ENABLED=false` 后重启（回到只用知识库） |
| 只停真实、保留链路联调 | `LLM_ENABLED=true` + `LLM_ADAPTER=mock` |
| 彻底移除 | `LLM_ADAPTER=disabled` 即可，适配器不会被装配 |

适配器是**独立 Bean 装配**的，回滚不需要动 `QaService`、不需要动数据库、不需要改配置结构。

### 10.5 生产注意

1. Key 只放部署机的环境变量或密钥管理服务，**不要**写进 `application.yml`、镜像层或提交进仓库的启动脚本；
2. `LLM_READ_TIMEOUT_MS` 与 `LLM_CALL_BUDGET_MS` 决定用户等待上限，建议先按默认值观察真实延迟再调；
3. 429/5xx 会自动重试 1 次，仍失败则回退知识库原文（`resultType=FALLBACK`）；
   监控上应把 `model_call_event.status=FAILED` 与 `fallback_used` 分开统计；
4. 真实调用会产生费用：压测时优先用 `adapter=mock`，或把 `LLM_CALL_BUDGET_MS` 调小。
