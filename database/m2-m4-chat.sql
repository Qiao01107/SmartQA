-- ============================================================
-- SmartQA  M2 多轮对话 + M4 问答可靠性降级  建表脚本
-- 目标库：smartques（与 backend/src/main/resources/application.yml 一致）
-- 执行：mysql -uroot -p smartques < database/m2-m4-chat.sql
-- 说明：仅新增两张表，不改动任何已有表（chatting 等保持原样）。
-- ============================================================

SET NAMES utf8mb4;

-- ----------------------------
-- 会话表：一次“新建对话 / 重置对话”= 一行
-- ----------------------------
DROP TABLE IF EXISTS `chat_conversation`;
CREATE TABLE `chat_conversation` (
  `conversationId` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '会话唯一标识（UUID 去横线）',
  `phone` varchar(13) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '归属用户手机号（= 令牌身份）',
  `title` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL COMMENT '会话标题（取首条提问前 20 字）',
  `createTime` datetime NOT NULL COMMENT '创建时间',
  `updateTime` datetime NOT NULL COMMENT '最近活跃时间',
  PRIMARY KEY (`conversationId`) USING BTREE,
  INDEX `idx_conversation_phone`(`phone`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'M2 多轮对话会话' ROW_FORMAT = DYNAMIC;

-- ----------------------------
-- 消息表：一轮问答 = 两行（customer / server）
-- ----------------------------
DROP TABLE IF EXISTS `chat_message`;
CREATE TABLE `chat_message` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键（同时用于上下文排序）',
  `conversationId` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '所属会话',
  `speaker` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT 'customer=用户 / server=系统',
  `content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '消息正文',
  `evidenceJson` text CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL COMMENT '回答依据 JSON（仅 server 行有值）',
  `answerStatus` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL COMMENT 'NORMAL/DIRECT/FALLBACK/INSUFFICIENT/ERROR',
  `speakDate` datetime NOT NULL COMMENT '发生时间',
  PRIMARY KEY (`id`) USING BTREE,
  INDEX `idx_message_conversation`(`conversationId`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'M2 会话消息' ROW_FORMAT = DYNAMIC;

-- 回滚（如需）：
-- DROP TABLE IF EXISTS `chat_message`;
-- DROP TABLE IF EXISTS `chat_conversation`;
