-- V71: 图形验证码、密保问题与忘记密码挑战（自助找回通道 v1）。
--
-- 三张表共用同一条边界：明文密钥类数据（验证码答案、密保答案）在服务层即完成 BCrypt，
-- 落库的只有摘要；挑战/验证码都是一次性事实，消费/作废后由签发路径尽力清理。
--
--   auth_captcha              匿名签发的 4 位图形验证码（登录 + 忘记密码挑战共用入口）。
--                             一次性语义：无论校验对错，一次尝试即作废（consumed_at CAS）。
--   account_security_question 账号密保问答（答案 BCrypt 摘要）。整体替换写：先删后插
--                             与应用层 UnitOfWork 同事务。题目键取自服务端固定目录。
--   auth_reset_challenge      忘记密码挑战（手机号+全名过闸后签发）。状态机
--                             PENDING → CONSUMED/INVALIDATED；答案错误预算 5 次耗尽即作废。
--
-- 分类口径：三张表的查询都不带 tenant 谓词（验证码/挑战在匿名时刻尚无租户上下文；
-- 密保问答按 account_id 收窄），故 captcha 为 GLOBAL、密保与挑战为 USER_OWNED（归属列 account_id）。

CREATE TABLE auth_captcha (
    id          BINARY(16)  NOT NULL COMMENT '验证码标识（PublicId，UUIDv7），客户端原样回传',
    purpose     VARCHAR(24) NOT NULL COMMENT '用途标记（AUTH = 登录/找回通用）',
    code_hash   VARCHAR(60) NOT NULL COMMENT '4 位答案的 BCrypt 摘要；明文渲染后即丢弃',
    created_at  DATETIME(6) NOT NULL,
    expires_at  DATETIME(6) NOT NULL COMMENT '签发 +300s',
    consumed_at DATETIME(6) NULL COMMENT '消费时刻；非空即作废（答对答错都算消费）',
    PRIMARY KEY (id),
    KEY idx_captcha_expiry (expires_at)
) ENGINE = InnoDB COMMENT 'GLOBAL 表：匿名签发，尚无租户上下文；一次性事实';

CREATE TABLE account_security_question (
    id          BINARY(16)  NOT NULL,
    account_id  BINARY(16)  NOT NULL,
    question_key VARCHAR(32) NOT NULL COMMENT '服务端固定目录的题目键（SecurityQuestionCatalog）',
    answer_hash VARCHAR(60) NOT NULL COMMENT '归一化答案的 BCrypt 摘要；明文不落库不进日志',
    created_at  DATETIME(6) NOT NULL,
    updated_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_security_account_question (account_id, question_key),
    CONSTRAINT fk_security_question_account FOREIGN KEY (account_id) REFERENCES account (id)
) ENGINE = InnoDB COMMENT 'USER_OWNED：账号密保问答；登记为整体替换（先删后插同事务）';

CREATE TABLE auth_reset_challenge (
    id                 BINARY(16)  NOT NULL COMMENT '挑战标识（PublicId），客户端作答时回传',
    account_id         BINARY(16)  NOT NULL COMMENT '挑战目标账号（手机号+全名过闸后定位）',
    status             VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/CONSUMED/INVALIDATED',
    failed_attempts    INT         NOT NULL DEFAULT 0 COMMENT '答案错误累计；达 5 次挑战作废',
    max_attempts       INT         NOT NULL DEFAULT 5,
    created_at         DATETIME(6) NOT NULL,
    expires_at         DATETIME(6) NOT NULL COMMENT '签发 +900s',
    consumed_at        DATETIME(6) NULL,
    invalidated_at     DATETIME(6) NULL,
    invalidated_reason VARCHAR(128) NULL,
    PRIMARY KEY (id),
    KEY idx_reset_challenge_account (account_id, status),
    KEY idx_reset_challenge_expiry (expires_at)
) ENGINE = InnoDB COMMENT 'USER_OWNED：忘记密码挑战；状态迁移按期望状态 CAS';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('auth_captcha', 'GLOBAL', NULL, NULL, 0, 'code_hash',
     1, '验证码签发于匿名时刻，尚无租户上下文；按 expires_at 清理', 'identity',
     'V71__auth_captcha_and_security_question.sql'),
    ('account_security_question', 'USER_OWNED', NULL, 'account_id', 0, 'answer_hash',
     NULL, NULL, 'identity',
     'V71__auth_captcha_and_security_question.sql'),
    ('auth_reset_challenge', 'USER_OWNED', NULL, 'account_id', 0, NULL,
     1, NULL, 'identity',
     'V71__auth_captcha_and_security_question.sql');
