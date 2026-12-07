# SmartQA M2/M4 数据库增量迁移说明

- 项目：SmartQA 智慧问答系统
- 分支：`qt`
- 迁移目标：为多轮会话（M2）与调用可靠性审计（M4）新增 4 张表
- 涉及文件：
  - `database/precheck-qa-session-and-reliability.sql`（只读预检）
  - `database/migration-qa-session-and-reliability.sql`（增量 up）
  - `database/rollback-qa-session-and-reliability.sql`（改名式回退，无删除）
  - `database/backup/smartques-before-m2m4-20261203-193756.sql`（迁移前备份，已加入 `.gitignore`）

## 一、迁移原则（与任务书一致）

| 约束 | 落实情况 |
|---|---|
| 不重建数据库 | 只执行 `CREATE TABLE IF NOT EXISTS`，未执行 `数据库.sql` 中的任何 `DROP TABLE` |
| 只做增量 | 4 张新表；未 `ALTER` / `DROP` 任何既有表 |
| 不删除原有数据 | 迁移前后既有表行数逐一核对，结果完全一致（见第五节） |
| 旧 `chatting` 表保留 | 未改动；新链路只写 `qa_message`，不做双写 |
| 外键不级联删除 | 4 张表全部 `ON DELETE RESTRICT` |
| 字符集一致 | 全部 `utf8mb4` / `utf8mb4_0900_ai_ci`，与既有库一致 |
| 执行前备份 | 已用 `mysqldump` 备份到 `database/backup/` |

## 二、执行顺序

```bash
# 0) 进入项目根目录
cd D:/School/3/up/软工/SmartQA

# 1) 备份（必须成功后再继续）
mkdir -p database/backup
mysqldump -uroot -p --single-transaction --routines --triggers \
  --default-character-set=utf8mb4 smartques \
  > database/backup/smartques-before-m2m4-$(date +%Y%m%d-%H%M%S).sql

# 2) 只读预检：确认 4 张表都还不存在、既有表结构未被占用
mysql -uroot -p smartques < database/precheck-qa-session-and-reliability.sql

# 3) 增量迁移
mysql -uroot -p smartques < database/migration-qa-session-and-reliability.sql

# 4) 核对（见第五节 SQL）
```

预检脚本是只读的（只有 `SELECT` / `SHOW`），不会产生任何写入；它的核心输出是
「待建表已存在」计数，必须为 `0` 才继续。

## 三、新增表结构（以实际库为准）

### 3.1 `qa_session`（会话主表，12 列）

| 列 | 类型 | 空 | 默认 | 说明 |
|---|---|---|---|---|
| `session_id` | `CHAR(36)` ascii_bin | NO | — | 主键，UUID，服务端生成 |
| `owner_id` | `VARCHAR(64)` | NO | — | 所有者 = JWT 身份，绝不取自请求体 |
| `status` | `VARCHAR(16)` ascii_bin | NO | `ACTIVE` | `ACTIVE` / `CLOSED` |
| `title` | `VARCHAR(120)` | YES | NULL | 首轮问题摘要，可为空 |
| `turn_count` | `INT` | NO | 0 | 已完成轮数 |
| `context_epoch` | `INT` | NO | 1 | 上下文代次，重置 +1 |
| `context_reset_at` | `DATETIME(3)` | YES | NULL | 最近一次重置时间 |
| `created_at` | `DATETIME(3)` | NO | — | 创建时间 |
| `updated_at` | `DATETIME(3)` | NO | — | 更新时间 |
| `last_active_at` | `DATETIME(3)` | NO | — | 最近活跃时间 |
| `closed_at` | `DATETIME(3)` | YES | NULL | 关闭时间 |
| `version` | `INT` | NO | 0 | 乐观锁版本号 |

索引：

- `PRIMARY (session_id)`
- `idx_qa_session_owner_created (owner_id, created_at)`
- `idx_qa_session_owner_status (owner_id, status, last_active_at)`

外键：`fk_qa_session_owner` → `wechat_users(phone)`，`ON DELETE RESTRICT`。

### 3.2 `qa_message`（消息表，21 列）

| 列 | 类型 | 空 | 默认 | 说明 |
|---|---|---|---|---|
| `message_id` | `BIGINT` AI | NO | — | 主键 |
| `session_id` | `CHAR(36)` | NO | — | 所属会话 |
| `owner_id` | `VARCHAR(64)` | NO | — | 冗余所有者，便于按人查询与鉴权 |
| `role` | `VARCHAR(16)` | NO | — | `USER` / `ASSISTANT` |
| `turn_index` | `INT` | NO | — | 轮次序号（同一轮 USER/ASSISTANT 相同） |
| `context_epoch` | `INT` | NO | 1 | 写入时的上下文代次 |
| `request_id` | `VARCHAR(64)` | NO | — | 幂等键组成部分 |
| `original_question` | `VARCHAR(500)` | YES | NULL | 用户原问题 |
| `resolved_question` | `VARCHAR(500)` | YES | NULL | 指代消解后的问题 |
| `rewrite_applied` | `TINYINT(1)` | NO | 0 | 本轮是否改写 |
| `rewrite_reason` | `VARCHAR(32)` | YES | NULL | `PRONOUN_RESOLVED` / `ELLIPTICAL_COMPLETED` |
| `answer` | `MEDIUMTEXT` | YES | NULL | 回答正文（ASSISTANT 行） |
| `answer_mode` | `VARCHAR(16)` | YES | NULL | `DIRECT` / `GENERATED` / `FALLBACK` |
| `result_type` | `VARCHAR(16)` | YES | NULL | 业务结果五分类 |
| `status` | `VARCHAR(16)` | YES | NULL | `SUCCESS` / `INSUFFICIENT` / `ERROR` |
| `error_code` | `VARCHAR(48)` | YES | NULL | 稳定错误码 |
| `model_mode` | `VARCHAR(16)` | YES | NULL | `MOCK` / `REAL` / `DISABLED` |
| `answer_source_type` | `VARCHAR(16)` | YES | NULL | 答案主来源类型 |
| `degraded` | `TINYINT(1)` | NO | 0 | 是否降级 |
| `latency_ms` | `INT` | YES | NULL | 本轮耗时 |
| `created_at` | `DATETIME(3)` | NO | — | 写入时间 |

索引：

- `PRIMARY (message_id)`
- `uk_qa_message_request (session_id, request_id, role)` ← **幂等唯一键**
- `idx_qa_message_session_turn (session_id, turn_index)`
- `idx_qa_message_owner_created (owner_id, created_at)`

外键：`fk_qa_message_session` → `qa_session(session_id)`，`ON DELETE RESTRICT`。

> 幂等机制说明：同一 `(session_id, request_id, role)` 只能存在一行。
> 客户端重试同一 `requestId` 时，第二次写入触发唯一键冲突，
> `SessionService.record` 捕获 `DuplicateKeyException` 并返回 `null`，
> 由 `ConversationService` 回放首次结果，**不会重复保存**。

### 3.3 `answer_evidence`（回答证据绑定，10 列）

| 列 | 类型 | 空 | 说明 |
|---|---|---|---|
| `id` | `BIGINT` AI | NO | 主键 |
| `message_id` | `BIGINT` | NO | 绑定到哪条助手消息 |
| `evidence_id` | `VARCHAR(64)` | NO | 证据 ID（`EV-xxxx`） |
| `source_type` | `VARCHAR(16)` | NO | `FAQ` / `TEMPLATE` / `GRAPH` |
| `source_id` | `VARCHAR(200)` | NO | 真实来源 ID（FAQ 主键 / 模板 ID / `bid:..\|rel:..\|bid:..`） |
| `content_snippet` | `VARCHAR(500)` | YES | 证据原文截断 |
| `score` | `DECIMAL(10,6)` | YES | 检索得分 |
| `retrieval_method` | `VARCHAR(48)` | YES | 检索方法标识 |
| `source_snapshot` | `VARCHAR(500)` | YES | 来源快照（版本/时间等） |
| `created_at` | `DATETIME(3)` | NO | 写入时间 |

索引：`PRIMARY (id)`、`idx_answer_evidence_message (message_id)`、
`idx_answer_evidence_source (source_type, source_id)`。

外键：`fk_answer_evidence_message` → `qa_message(message_id)`，`ON DELETE RESTRICT`。

> `source_id` 非空（`NOT NULL`）是刻意的：任务书要求「无证据返回空来源」，
> 因此不存在「有证据行但来源为空」的脏数据。

### 3.4 `model_call_event`（模型调用审计，13 列）

| 列 | 类型 | 空 | 默认 | 说明 |
|---|---|---|---|---|
| `event_id` | `BIGINT` AI | NO | — | 主键 |
| `request_id` | `VARCHAR(64)` | NO | — | 关联请求 |
| `session_id` | `CHAR(36)` | YES | NULL | 关联会话（单轮问答为 NULL） |
| `provider` | `VARCHAR(32)` | NO | — | 供应商/适配器标识（`disabled` / `mock`） |
| `model_mode` | `VARCHAR(16)` | NO | — | `MOCK` / `REAL` / `DISABLED` |
| `status` | `VARCHAR(16)` | NO | — | `SUCCESS` / `FAILED` / `DISABLED` |
| `error_type` | `VARCHAR(32)` | YES | NULL | `TIMEOUT` / `RATE_LIMITED` / `UPSTREAM_SERVER_ERROR` / `NETWORK_ERROR` / `AUTH_FAILED` / `EMPTY_RESPONSE` / `INVALID_STRUCTURE` |
| `upstream_status` | `INT` | YES | NULL | 上游 HTTP 状态 |
| `latency_ms` | `INT` | YES | NULL | 总耗时 |
| `retry_count` | `INT` | NO | 0 | 实际重试次数（上限 1） |
| `fallback_used` | `TINYINT(1)` | NO | 0 | 是否走了本地知识回退 |
| `degraded_sources` | `VARCHAR(120)` | YES | NULL | 不可用来源列表 |
| `created_at` | `DATETIME(3)` | NO | — | 写入时间 |

索引：`PRIMARY (event_id)`、`idx_model_call_request (request_id)`、
`idx_model_call_session (session_id)`、`idx_model_call_created (created_at)`。

> 该表**只记录状态、耗时、失败类型与降级信息**，不记录 API Key、JWT、
> 完整提问或完整回答。写入失败只打 WARN，不影响问答主流程。

## 四、迁移前后核对结果（真实执行）

| 核对项 | 迁移前 | 迁移后 | 结论 |
|---|---|---|---|
| `qa_session` 列数 | 不存在 | 12 | 一致 |
| `qa_message` 列数 | 不存在 | 21 | 一致 |
| `answer_evidence` 列数 | 不存在 | 10 | 一致 |
| `model_call_event` 列数 | 不存在 | 13 | 一致 |
| `uk_qa_message_request` 唯一键 | — | 存在 | 一致 |
| 外键 `fk_qa_session_owner` | — | `wechat_users` / RESTRICT | 一致 |
| 外键 `fk_qa_message_session` | — | `qa_session` / RESTRICT | 一致 |
| 外键 `fk_answer_evidence_message` | — | `qa_message` / RESTRICT | 一致 |

既有数据行数（迁移前后完全相同）：

| 表 | 行数 |
|---|---|
| `wechat_users` | 3 |
| `question` | 3 |
| `question_template` | 3 |
| `chatting` | 0 |
| `search_time` | 13 |
| `user_collectible` | 2 |
| `feedback_users` | 1 |

核对 SQL（可重复执行，只读）：

```sql
SELECT TABLE_NAME, COUNT(*) AS col_count
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = 'smartques'
  AND TABLE_NAME IN ('qa_session','qa_message','answer_evidence','model_call_event')
GROUP BY TABLE_NAME;

SELECT TABLE_NAME, INDEX_NAME, NON_UNIQUE,
       GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = 'smartques'
  AND TABLE_NAME IN ('qa_session','qa_message','answer_evidence','model_call_event')
GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE;

SELECT CONSTRAINT_NAME, TABLE_NAME, REFERENCED_TABLE_NAME, DELETE_RULE
FROM information_schema.REFERENTIAL_CONSTRAINTS
WHERE CONSTRAINT_SCHEMA = 'smartques'
  AND TABLE_NAME IN ('qa_session','qa_message','answer_evidence','model_call_event');
```

## 五、应用层回退方案

回退分三级，**默认只用第 1 级**。

### 第 1 级（默认）：只回退代码，不动数据库

```bash
git revert --no-commit 9350086 509f866   # 或回退到 2a8fee0
git commit -m "revert(qt): roll back M2/M4 application layer"
```

理由：迁移前的代码（`2a8fee0` 及更早）完全不访问这 4 张新表。
新表留在库里不影响旧代码启动与运行，已产生的会话/证据/审计数据也不会丢。
**这是唯一推荐的回退方式。**

### 第 2 级：停写但保留数据

把 `llm.enabled=false`、`LLM_ADAPTER=disabled`，并在网关层关闭
`/qa/session*` 路由；`/qa/ask` 不带 `sessionId` 时仍是第二阶段单轮行为，
不写任何会话数据。此时新表数据完整保留，可随时恢复。

### 第 3 级：彻底摘除表（仅在确认不再需要时）

```bash
# 必须先完成第 1 级（应用已不再写新表），否则业务写入会因表不存在而失败
mysql -uroot -p smartques < database/rollback-qa-session-and-reliability.sql
```

该脚本只做 `RENAME TABLE` 到 `zz_archive_*`，**不含任何 `DROP` / `TRUNCATE` / `DELETE`**。
数据与索引原样保留，把表名改回即可完整恢复（脚本末尾附有恢复语句）。

## 六、不因应用回滚删除有效新业务数据

任务书明确要求「不因应用回滚删除有效新业务数据」，本方案对应落实为：

1. 第 1 级回退完全不触碰数据库；
2. 第 2 级回退只停写，不删数据；
3. 第 3 级回退是改名归档，不是删除；
4. 项目不提供任何自动清理会话/证据的脚本或定时任务；
5. `answer_evidence` 与 `qa_message` 的外键是 `RESTRICT` 而非 `CASCADE`，
   即使误删父行也会被数据库拒绝，不会静默连带删除证据。

## 七、已知限制

- 4 张新表没有分区、没有冷热分离，`qa_message.answer` 为 `MEDIUMTEXT`，
  长期运行后单表体积会增长；当前阶段不做归档，属于已知未处理项。
- `model_call_event` 无 TTL 清理策略，同样只增不减。
- 迁移脚本未包含 `qa_session.title` 的回填逻辑（历史会话无标题时保持 `NULL`）。
