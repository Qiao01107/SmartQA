# SmartQA 部署与本地复现指南（M6–M9）

- 适用版本：`qt` 分支 `9e61f49` 及之后
- 本轮**不接入真实模型**：默认 `LLM_ENABLED=false`、`LLM_ADAPTER=disabled`
- 文中的口令、密钥一律用环境变量占位，仓库内不出现任何真实值

## 一、运行时依赖

| 组件 | 版本 | 必需 | 说明 |
|---|---|---|---|
| JDK | 21 | 是 | 项目 `maven.compiler.release=21` |
| MySQL | 8.0 | 是 | 库名默认 `smartques` |
| Neo4j | 5.x（测试用 5.26.0） | 是 | 未配置 `NEO4J_PASSWORD` 时**启动即失败**，不会静默降级 |
| Node.js | 18+ | 前端构建需要 | Vite 7 |

## 二、环境变量

### 2.1 必需

| 变量 | 说明 |
|---|---|
| `DB_USER` / `DB_PASSWORD` | MySQL 账号；`DB_PASSWORD` 无默认值时必须显式提供 |
| `NEO4J_URI` | 默认 `bolt://127.0.0.1:7687` |
| `NEO4J_USER` | 默认 `neo4j` |
| `NEO4J_PASSWORD` | **必填**；缺失时 `Neo4jConfig` 直接抛异常 |
| `JWT_SECRET` | 签发/校验令牌，生产必须替换 |

### 2.2 多轮上下文（M6 新增，均可选）

| 变量 | 对应配置 | 默认 | 说明 |
|---|---|---|---|
| `QA_CONTEXT_MAX_TURNS` | `qa.context.max-turns` | 3 | 0 = 关闭历史（退化为单轮） |
| `QA_CONTEXT_MAX_CHARS` | `qa.context.max-chars` | 800 | 历史总字数；0 = 关闭 |
| `QA_CONTEXT_MAX_MESSAGE_CHARS` | `qa.context.max-message-chars` | 240 | 单条历史上限（下限 40） |

硬上限：10 轮 / 4000 字 / 1200 字。配置写大也不会突破，服务启动时按区间收敛。

### 2.3 模型（本轮保持关闭）

| 变量 | 本轮取值 |
|---|---|
| `LLM_ENABLED` | `false` |
| `LLM_ADAPTER` | `disabled` |
| `LLM_BASE_URL` / `LLM_MODEL` / `LLM_API_KEY` | **留空** |

> 置为 `aliyun` 但缺字段时，装配层会退化为 `DisabledModelClient` 并在日志说明缺失项，
> 不会用 Mock 冒充真实模型。

## 三、数据库迁移（增量）

```bash
# 1) 只读预检查：确认 4 张新表尚未存在
mysql -h127.0.0.1 -u "$DB_USER" -p smartques < database/precheck-qa-session-and-reliability.sql

# 2) 备份（必须）
mysqldump -h127.0.0.1 -u "$DB_USER" -p smartques > backup-smartques-$(date +%Y%m%d).sql

# 3) 执行迁移
mysql -h127.0.0.1 -u "$DB_USER" -p smartques < database/migration-qa-session-and-reliability.sql
```

迁移脚本只含 `CREATE TABLE IF NOT EXISTS`，不含 `DROP/TRUNCATE/DELETE`，
也不 `ALTER` 既有业务表。这一点由 `SchemaMigrationIntegrationTest` 自动校验。

回滚见 `database/rollback-qa-session-and-reliability.sql`（仅删本阶段新增表；
执行前请确认这些表内没有需要保留的审计数据）。

## 四、启动

```bash
# 后端（读取项目根目录 .env，端口 8081）
./start-backend.bat

# 或手动
cd backend
mvn -o clean package -DskipTests
java -jar target/springboot-0.0.1-SNAPSHOT.jar --server.port=8081
```

前端：

```bash
cd web
npm install      # 首次
npm run build    # 产物在 dist/，构建时不清空目录（emptyOutDir=false）
npm run dev      # 本地开发，/api 代理到 8081
```

小程序：微信开发者工具打开 `miniprogram/`，`utils/config.js` 的 `baseUrl` 指向后端。
新增页面 `pages/chat/chat` 已注册在 `app.json`，入口在「个人中心 → 多轮智能问答」。

## 五、本地/CI 测试环境搭建（可复现）

### 5.1 前提

- MySQL 可用（端口 3306），库 `smartques` 已导入基线数据；
- 图谱数据：导入 `database/it-graph-fixture.cypher`（含显式 `bid`，缺 `bid` 的节点会被
  `GraphEvidenceService` 跳过）；
- **Neo4j 服务可用**。若机器上没有 Neo4j / Docker 未运行，可用项目自带的嵌入式实例。

### 5.2 启动嵌入式 Neo4j（测试专用）

`backend` 的 test 依赖里已包含 `org.neo4j.test:neo4j-harness:5.26.0`，
它启动的是**真实图数据库引擎**（真实事务、真实 Cypher、真实 Bolt），只是实例生命周期由测试管理。

```bash
cd backend
mvn -o test-compile
mvn -o dependency:copy-dependencies -DoutputDirectory=target/test-lib -DincludeScope=test

# 前台启动，监听 bolt://127.0.0.1:7687，认证关闭（密码任意）
java -cp "target/test-classes;target/classes;target/test-lib/*" \
     com.example.springboot.support.Neo4jDevServer
```

启动时会自动导入 `database/it-graph-fixture.cypher`，日志出现
`[Neo4j] 已就绪：bolt://127.0.0.1:7687` 即可。

> Windows 上类路径过长会报 `Argument list too long`，所以先 `copy-dependencies`
> 再用 `target/test-lib/*` 通配符，而不是把整串 classpath 塞进命令行。

### 5.3 准备鉴权测试账号（增量写入）

`ApiSecurityIntegrationTest` 是真实 HTTP 测试，需要三个专用账号。不要复用既有账号口令：

```bash
cd backend
# 先加载 .env（提供 DB_USER / DB_PASSWORD），再执行
java -cp "target/test-classes;target/classes;target/test-lib/*" \
     com.example.springboot.support.TestAccountProvisioner
```

行为：

- 创建/更新 `it_super`（超管）、`it_admin`（普管）、`13900000001`（小程序用户，`userStatus='0'`）；
- 口令每次运行**随机生成**，BCrypt 落库，明文写入 `backend/target/it-accounts.properties`；
- 只做 `INSERT ... ON DUPLICATE KEY UPDATE`，**不删除任何既有数据**。

### 5.4 执行测试

```bash
cd backend
# 1) 起后端（ApiSecurityIntegrationTest 需要真实 HTTP）
java -jar target/springboot-0.0.1-SNAPSHOT.jar --server.port=8081 &

# 2) 加载环境变量并跑全量测试
set -a; . ../.env; . target/it-accounts.properties; set +a
mvn -o test
```

预期：**278 项，0 失败，0 错误，2 跳过**（RAG 召回评估开关未开、Windows 无符号链接权限）。

只跑某一部分：

```bash
mvn -o test -Dtest=MultiTurnContextIntegrationTest     # 多轮上下文
mvn -o test -Dtest=QaChainBranchRegressionTest         # 八条链路
mvn -o test -Dtest=SessionConcurrencyIntegrationTest   # 并发重复提交
mvn -o test -Dtest=ApiSecurityIntegrationTest          # 9 项鉴权（需后端）
mvn -o test -Dtest=GraphEvidenceRealNeo4jTest          # 真实图谱（需 Neo4j）
```

## 六、前端构建产物（M8）

| chunk | 体积 | 是否首屏 |
|---|---|---|
| `index`（业务入口） | 10.02 KB | 是 |
| `vendor` | 264.55 KB | 是 |
| `vendor-element` | 788.90 KB | 是 |
| `vendor-vue` | 154.14 KB | 是 |
| `vendor-vis` | 621.64 KB | **否**（打开图谱类页面时按需加载） |
| `index-*.css` | 582.22 KB | 是 |

`chunkSizeWarningLimit` 设为 800 KB，原因与取舍见报告 4.3：两个超限 chunk 均为第三方库，
Element Plus 的逐组件注册实测无收益且回归风险高。

## 七、常见问题

| 现象 | 原因 | 处理 |
|---|---|---|
| 启动报「Neo4j 连接未配置」 | 未设置 `NEO4J_PASSWORD` | 设置变量，或按 5.2 起嵌入式实例 |
| 测试全部 `ApplicationContext failure` | 同上 | 同上 |
| `ApiSecurityIntegrationTest` 全跳过 | 未提供 `SMARTQA_TEST_*` 或后端未启动 | 按 5.3 / 5.4 执行 |
| 并发用例偶发死锁 | M9 之前的版本 | 升级到 `9e61f49` 及之后 |
| 小程序登录后立刻被踢回登录页 | 令牌过期或 `JWT_SECRET` 变更 | 重新登录；确认后端未换密钥 |
| 重启后端后旧令牌失效 | 令牌撤销表/密钥变化 | 属预期，重新登录 |

## 八、安全注意事项

1. `.env`、`target/it-accounts.properties` 均不得入库；`.gitignore` 已覆盖。
2. 生产环境必须替换 `JWT_SECRET`，并限制 `/qa/**` 的调用方仅小程序用户。
3. 日志中不输出用户问题正文与令牌；`ModelProperties.toString()` 只输出「是否已配置」。
4. 升级到真实模型前，先确认 `LLM_API_KEY` 只通过环境变量注入，且不写入任何配置文件。
