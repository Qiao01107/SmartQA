-- ============================================================
-- SmartQA M2/M4 增量迁移 · 只读预检查（precheck）
-- ------------------------------------------------------------
-- 用途：在执行 migration-qa-session-and-reliability.sql 之前，
--       核对真实库的版本、字符集、既有表结构与待建表状态。
-- 安全性：本文件只包含 SELECT / SHOW，不含任何 DDL/DML，可重复执行。
-- 期望：第 4 节「待建表已存在」返回 0 行；若返回行，说明迁移已执行过，
--       不要再重复执行（up 脚本本身也会因表已存在而失败，属预期保护）。
-- ============================================================

-- 1) 版本与默认字符集
SELECT VERSION() AS mysql_version,
       @@character_set_database AS db_charset,
       @@collation_database AS db_collation,
       DATABASE() AS current_schema;

-- 2) 既有业务表是否齐全（迁移不得依赖、也不得修改它们）
SELECT table_name, engine, table_collation, table_rows
FROM information_schema.tables
WHERE table_schema = DATABASE()
  AND table_name IN ('wechat_users', 'question', 'question_template', 'chatting',
                     'search_time', 'user_collectible', 'feedback_users')
ORDER BY table_name;

-- 3) 关键既有列的类型/长度/字符集（新表外键必须与之匹配）
SELECT table_name, column_name, column_type, is_nullable, character_set_name, collation_name
FROM information_schema.columns
WHERE table_schema = DATABASE()
  AND table_name IN ('wechat_users', 'chatting', 'question')
ORDER BY table_name, ordinal_position;

-- 4) 待建表是否已存在（期望 0 行）
SELECT table_name
FROM information_schema.tables
WHERE table_schema = DATABASE()
  AND table_name IN ('qa_session', 'qa_message', 'answer_evidence', 'model_call_event');

-- 5) 既有数据量快照（迁移前后对比用，确认原数据未被改动）
SELECT 'wechat_users' AS table_name, COUNT(*) AS row_count FROM wechat_users
UNION ALL SELECT 'question', COUNT(*) FROM question
UNION ALL SELECT 'question_template', COUNT(*) FROM question_template
UNION ALL SELECT 'chatting', COUNT(*) FROM chatting
UNION ALL SELECT 'search_time', COUNT(*) FROM search_time
UNION ALL SELECT 'user_collectible', COUNT(*) FROM user_collectible
UNION ALL SELECT 'feedback_users', COUNT(*) FROM feedback_users;

-- 6) 既有索引与外键快照（确认迁移未触碰旧表约束）
SELECT table_name, index_name, column_name, non_unique
FROM information_schema.statistics
WHERE table_schema = DATABASE()
  AND table_name IN ('wechat_users', 'question', 'chatting')
ORDER BY table_name, index_name, seq_in_index;

SELECT table_name, constraint_name, referenced_table_name, delete_rule, update_rule
FROM information_schema.referential_constraints
WHERE constraint_schema = DATABASE()
ORDER BY table_name, constraint_name;
