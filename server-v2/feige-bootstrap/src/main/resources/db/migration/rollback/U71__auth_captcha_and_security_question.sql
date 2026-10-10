-- Rollback V71：移除图形验证码、密保问答与忘记密码挑战表。
-- 写侧自 V71 起依赖这三张表（登录验证码闸、密保登记/作答、重置挑战），
-- 回滚后登录会撞 Unknown table，须先回退对应版本的应用。
DROP TABLE IF EXISTS `auth_reset_challenge`;
DROP TABLE IF EXISTS `account_security_question`;
DROP TABLE IF EXISTS `auth_captcha`;
