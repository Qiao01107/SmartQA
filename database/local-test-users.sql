-- ============================================================
-- 本地开发库：集成测试所需的微信用户（仅本地环境，勿用于生产）
-- ------------------------------------------------------------
-- 为什么需要：qa_session.owner_id 外键指向 wechat_users(phone)，
-- 而多轮会话 / 追问 / 隔离类集成测试固定使用
-- 13700000099（USER_A）与 13800138000（USER_B）作为身份。
-- 库中缺这两行会让所有会话类集成测试报外键 DataIntegrityViolation。
-- 依据：docs/development/STAGE_M5_FINAL_TEST_REPORT.md 同项结论。
--
-- 只做 INSERT IGNORE，不删除、不修改任何既有数据。
-- 口令列沿用本地测试账号 13900000001 的 BCrypt 值，仅用于占位，
-- 测试用例通过 JwtService 直接签发令牌，不做登录校验。
-- ============================================================
SET NAMES utf8mb4;

INSERT IGNORE INTO wechat_users (weChatName, phone, userStatus, registerTime, profilePicture, password, cause)
SELECT '集成测试用户A', '13700000099', '0', NOW(), NULL, password, NULL
FROM wechat_users WHERE phone = '13900000001';

INSERT IGNORE INTO wechat_users (weChatName, phone, userStatus, registerTime, profilePicture, password, cause)
SELECT '集成测试用户B', '13800138000', '0', NOW(), NULL, password, NULL
FROM wechat_users WHERE phone = '13900000001';
