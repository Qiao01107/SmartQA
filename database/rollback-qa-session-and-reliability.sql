-- ============================================================
-- SmartQA M2/M4 增量迁移 · 回退（rollback）
-- ------------------------------------------------------------
-- 重要原则：应用回退 ≠ 删除数据。
--   1. 回退代码（git revert 到迁移前的提交）后，旧代码不会访问这 4 张新表，
--      新表可以原样保留，已产生的会话/证据/事件数据不受影响；
--   2. 因此「默认回退方案」是：只回退应用，不动数据库（本文件不需要执行）；
--   3. 只有在确认需要彻底摘除新表时，才执行下面的 RENAME（不是 DROP）：
--      数据被改名保留，可随时改回，绝不丢失；
--   4. 本文件不含任何 DROP / TRUNCATE / DELETE。
--
-- 执行顺序（如确需摘除）：
--   RENAME TABLE ... 之后，新的业务写入会失败（表不存在），
--   所以必须先把应用回退到不写新表的版本，再执行本脚本。
-- ============================================================

SET NAMES utf8mb4;

-- 先改名子表，再改名父表，避免外键约束阻塞（RENAME 保留外键关系与数据）。
RENAME TABLE
  `answer_evidence` TO `zz_archive_answer_evidence`,
  `model_call_event` TO `zz_archive_model_call_event`,
  `qa_message`      TO `zz_archive_qa_message`,
  `qa_session`      TO `zz_archive_qa_session`;

-- 恢复方式（把归档表改回原名，数据与索引原样保留）：
-- RENAME TABLE
--   `zz_archive_answer_evidence` TO `answer_evidence`,
--   `zz_archive_model_call_event` TO `model_call_event`,
--   `zz_archive_qa_message`      TO `qa_message`,
--   `zz_archive_qa_session`      TO `qa_session`;

-- 归档表确认不再需要后，由负责人另行评估是否清理；
-- 本项目不提供自动删除脚本，避免误删有效业务数据。
