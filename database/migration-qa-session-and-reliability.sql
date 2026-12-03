-- ============================================================
-- SmartQA M2/M4 增量迁移 · up
-- ------------------------------------------------------------
-- 新增 4 张表：qa_session / qa_message / answer_evidence / model_call_event
--
-- 硬约束（与任务书一致）：
--   1. 只做 CREATE TABLE IF NOT EXISTS，绝不 DROP / TRUNCATE / ALTER 既有表；
--   2. 不重建数据库，不改动 chatting / question / question_template / wechat_users；
--   3. 旧 chatting 表继续保留，新链路只写 qa_message，不做双写；
--   4. 所有表使用 utf8mb4 / utf8mb4_0900_ai_ci，与既有库一致；
--   5. 外键一律 ON DELETE RESTRICT：会话与证据是审计数据，不允许被级联删除。
--
-- 执行前必须：
--   - 运行 precheck-qa-session-and-reliability.sql 并确认「待建表已存在」为 0 行；
--   - 用 mysqldump 备份 smartques（见 docs/development/STAGE_M2_M4_MIGRATION.md）。
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 1;

-- ------------------------------------------------------------
-- 1. 会话
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `qa_session` (
  `session_id`     CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '会话唯一 ID（UUID，服务端生成）',
  `owner_id`       VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '会话所有者：JWT 身份（小程序用户 phone），绝不取自请求体',
  `status`         VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE / CLOSED',
  `title`          VARCHAR(120) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL COMMENT '会话标题（取自首轮问题摘要，可为空）',
  `turn_count`     INT NOT NULL DEFAULT 0 COMMENT '已完成的问答轮数（USER+ASSISTANT 记 1 轮）',
  `context_epoch`  INT NOT NULL DEFAULT 1 COMMENT '上下文代次：重置 +1，用于隔离重置前的历史',
  `context_reset_at` DATETIME(3) NULL DEFAULT NULL COMMENT '最近一次上下文重置时间；重置不删除历史',
  `created_at`     DATETIME(3) NOT NULL COMMENT '创建时间',
  `updated_at`     DATETIME(3) NOT NULL COMMENT '最近更新时间',
  `last_active_at` DATETIME(3) NOT NULL COMMENT '最近活跃时间',
  `closed_at`      DATETIME(3) NULL DEFAULT NULL COMMENT '关闭时间',
  `version`        INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本号（并发保护）',
  PRIMARY KEY (`session_id`),
  KEY `idx_qa_session_owner_status` (`owner_id`, `status`, `last_active_at`),
  KEY `idx_qa_session_owner_created` (`owner_id`, `created_at`),
  CONSTRAINT `fk_qa_session_owner` FOREIGN KEY (`owner_id`) REFERENCES `wechat_users` (`phone`)
    ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci ROW_FORMAT = DYNAMIC
  COMMENT = '多轮问答会话（M2）';

-- ------------------------------------------------------------
-- 2. 消息（一轮问答保存两条：USER + ASSISTANT）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `qa_message` (
  `message_id`        BIGINT NOT NULL AUTO_INCREMENT,
  `session_id`        CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `owner_id`          VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '冗余所有者，用于归属校验与按用户查询',
  `role`              VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'USER / ASSISTANT',
  `turn_index`        INT NOT NULL COMMENT '轮次序号，同一轮 USER 与 ASSISTANT 相同',
  `context_epoch`     INT NOT NULL DEFAULT 1 COMMENT '写入时所处的上下文代次',
  `request_id`        VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '幂等键：同一会话内同一 requestId 只保存一次',
  `original_question` VARCHAR(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL COMMENT '用户原始问题（仅 USER 行）',
  `resolved_question` VARCHAR(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL COMMENT '指代消解/补全后的问题（仅 USER 行）',
  `rewrite_applied`   TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否发生过改写',
  `rewrite_reason`    VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL DEFAULT NULL COMMENT '改写原因编码',
  `answer`            MEDIUMTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL COMMENT '回答正文（仅 ASSISTANT 行）',
  `answer_mode`       VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL DEFAULT NULL COMMENT 'DIRECT / FALLBACK / GENERATED',
  `result_type`       VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL DEFAULT NULL,
  `status`            VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL DEFAULT NULL COMMENT 'SUCCESS / INSUFFICIENT / ERROR',
  `error_code`        VARCHAR(48) CHARACTER SET ascii COLLATE ascii_bin NULL DEFAULT NULL,
  `model_mode`        VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL DEFAULT NULL COMMENT 'MOCK / REAL / DISABLED',
  `answer_source_type` VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL DEFAULT NULL,
  `degraded`          TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否发生了降级回退（M4）',
  `latency_ms`        INT NULL DEFAULT NULL,
  `created_at`        DATETIME(3) NOT NULL,
  PRIMARY KEY (`message_id`),
  UNIQUE KEY `uk_qa_message_request` (`session_id`, `request_id`, `role`),
  KEY `idx_qa_message_session_turn` (`session_id`, `turn_index`),
  KEY `idx_qa_message_owner_created` (`owner_id`, `created_at`),
  CONSTRAINT `fk_qa_message_session` FOREIGN KEY (`session_id`) REFERENCES `qa_session` (`session_id`)
    ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci ROW_FORMAT = DYNAMIC
  COMMENT = '多轮问答消息（M2）';

-- ------------------------------------------------------------
-- 3. 回答证据（一条回答可有多条证据）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `answer_evidence` (
  `id`               BIGINT NOT NULL AUTO_INCREMENT,
  `message_id`       BIGINT NOT NULL COMMENT '所属 ASSISTANT 消息',
  `evidence_id`      VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '响应内证据 ID（EV-…）',
  `source_type`      VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'FAQ / TEMPLATE / GRAPH',
  `source_id`        VARCHAR(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '真实来源标识（question.id / questionId#指纹 / bid+elementId）',
  `content_snippet`  VARCHAR(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL COMMENT '证据内容摘要（截断，避免整段知识/对话入库）',
  `score`            DECIMAL(10, 6) NULL DEFAULT NULL COMMENT '召回分数；图谱无分数时为 NULL',
  `retrieval_method` VARCHAR(48) CHARACTER SET ascii COLLATE ascii_bin NULL DEFAULT NULL,
  `source_snapshot`  VARCHAR(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL COMMENT '来源快照（模板文本 / 三元组原文 / 标准问法）',
  `created_at`       DATETIME(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_answer_evidence_message` (`message_id`),
  KEY `idx_answer_evidence_source` (`source_type`, `source_id`),
  CONSTRAINT `fk_answer_evidence_message` FOREIGN KEY (`message_id`) REFERENCES `qa_message` (`message_id`)
    ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci ROW_FORMAT = DYNAMIC
  COMMENT = '回答证据绑定（M2）';

-- ------------------------------------------------------------
-- 4. 模型调用事件（脱敏审计）
-- ------------------------------------------------------------
-- 刻意不存：API Key、JWT、提示词全文、用户问题全文、模型回答全文。
-- 只存：状态、耗时、失败分类、重试次数、降级标记、降级来源。
CREATE TABLE IF NOT EXISTS `model_call_event` (
  `event_id`         BIGINT NOT NULL AUTO_INCREMENT,
  `request_id`       VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '与问答请求关联（非用户内容）',
  `session_id`       CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL DEFAULT NULL COMMENT '无会话时为 NULL；不设外键，事件需独立留存',
  `provider`         VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'disabled / mock（真实供应商接入后追加）',
  `model_mode`       VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'MOCK / REAL / DISABLED',
  `status`           VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'SUCCESS / FAILED / DISABLED',
  `error_type`       VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL DEFAULT NULL COMMENT 'TIMEOUT / RATE_LIMITED / UPSTREAM_SERVER_ERROR / AUTH_FAILED / EMPTY_RESPONSE / INVALID_STRUCTURE / UNKNOWN',
  `upstream_status`  INT NULL DEFAULT NULL COMMENT '上游 HTTP 状态（若可获取）',
  `latency_ms`       INT NULL DEFAULT NULL COMMENT '累计耗时（含重试）',
  `retry_count`      INT NOT NULL DEFAULT 0 COMMENT '实际重试次数（0/1）',
  `fallback_used`    TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否触发本地知识回退',
  `degraded_sources` VARCHAR(120) CHARACTER SET ascii COLLATE ascii_bin NULL DEFAULT NULL COMMENT '本轮不可用的知识源，逗号分隔',
  `created_at`       DATETIME(3) NOT NULL,
  PRIMARY KEY (`event_id`),
  KEY `idx_model_call_request` (`request_id`),
  KEY `idx_model_call_created` (`created_at`),
  KEY `idx_model_call_session` (`session_id`)
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci ROW_FORMAT = DYNAMIC
  COMMENT = '模型调用脱敏事件（M4）';
