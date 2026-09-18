-- =====================================================================================
-- V7 社区运营、课程、AI 与审核（主执行文档 附录B Task 10 / Task 11）
--
-- 页面模板走 revision + release 双表：草稿可随意改，release 一经发布不可变，回滚=重新指向旧 revision。
-- AI 只做已授权内容的摘要与检索扩展，扣费与回补必须与账本同源。
-- =====================================================================================

CREATE TABLE board (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, code VARCHAR(48) NOT NULL, name VARCHAR(64) NOT NULL,
    kind VARCHAR(24) NOT NULL COMMENT 'NORMAL/LOST_AND_FOUND/ERRAND/SECONDHAND/SCHOOL', verified_only TINYINT(1) NOT NULL DEFAULT 0,
    sort_order INT NOT NULL DEFAULT 0, active TINYINT(1) NOT NULL DEFAULT 1, version BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (id), UNIQUE KEY uk_board_code (tenant_id, code), KEY idx_board_active (tenant_id, active, sort_order)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE board_moderator (
    tenant_id BIGINT NOT NULL, board_id BINARY(16) NOT NULL, account_id BINARY(16) NOT NULL,
    granted_by BINARY(16) NOT NULL, granted_at DATETIME(6) NOT NULL, revoked_at DATETIME(6) NULL,
    PRIMARY KEY (board_id, account_id), KEY idx_moderator_account (account_id, revoked_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：版主权限只在本校板块内生效';

CREATE TABLE topic (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, name VARCHAR(64) NOT NULL, state VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    created_at DATETIME(6) NOT NULL, PRIMARY KEY (id), UNIQUE KEY uk_topic_name (tenant_id, name)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE content_topic (
    tenant_id BIGINT NOT NULL, content_id BINARY(16) NOT NULL, topic_id BINARY(16) NOT NULL,
    PRIMARY KEY (content_id, topic_id), KEY idx_content_topic (topic_id, content_id)
) ENGINE = InnoDB;

CREATE TABLE announcement (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, title VARCHAR(200) NOT NULL, body_ciphertext LONGBLOB NOT NULL,
    state VARCHAR(16) NOT NULL COMMENT 'DRAFT/PUBLISHED/EXPIRED/WITHDRAWN', publish_at DATETIME(6) NULL, expire_at DATETIME(6) NULL,
    policy_version BIGINT NOT NULL, created_by BINARY(16) NOT NULL, version BIGINT NOT NULL DEFAULT 1, created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id), KEY idx_announcement_state (tenant_id, state, publish_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE ad_slot (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, placement VARCHAR(48) NOT NULL, creative_ciphertext LONGBLOB NULL,
    target_url VARCHAR(512) NULL, start_at DATETIME(6) NOT NULL, end_at DATETIME(6) NOT NULL, impressions_cap BIGINT NULL,
    state VARCHAR(16) NOT NULL, version BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (id), KEY idx_ad_slot (tenant_id, state, start_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE feedback_ticket (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, account_id BINARY(16) NULL, kind VARCHAR(32) NOT NULL,
    detail_ciphertext LONGBLOB NOT NULL, contact_ciphertext VARBINARY(512) NULL, state VARCHAR(16) NOT NULL COMMENT 'OPEN/HANDLING/CLOSED',
    handler_id BINARY(16) NULL, created_at DATETIME(6) NOT NULL, closed_at DATETIME(6) NULL, version BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (id), KEY idx_feedback_state (tenant_id, state, created_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE page_template (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, slug VARCHAR(96) NOT NULL, name VARCHAR(128) NOT NULL,
    state VARCHAR(16) NOT NULL COMMENT 'DRAFT/PUBLISHED/ARCHIVED', head_revision INT NOT NULL DEFAULT 0,
    published_revision INT NULL, version BIGINT NOT NULL DEFAULT 1, created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id), UNIQUE KEY uk_page_slug (tenant_id, slug)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE page_revision (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, template_id BINARY(16) NOT NULL, revision INT NOT NULL,
    schema_ciphertext LONGBLOB NOT NULL COMMENT '页面 schema 密文，含数据源绑定', schema_checksum CHAR(64) NOT NULL,
    created_by BINARY(16) NOT NULL, created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id), UNIQUE KEY uk_page_revision (template_id, revision), KEY idx_revision_tenant (tenant_id, template_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append-only：revision 不得原地修改';

CREATE TABLE page_release (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, template_id BINARY(16) NOT NULL, revision INT NOT NULL,
    state VARCHAR(24) NOT NULL COMMENT 'PENDING/RENDERING/PUBLISHED/FAILED/ROLLED_BACK', published_by BINARY(16) NOT NULL,
    published_at DATETIME(6) NULL, failure_reason VARCHAR(1024) NULL, rollback_of BINARY(16) NULL,
    PRIMARY KEY (id), KEY idx_page_release (template_id, state, published_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：发布走 Outbox，恢复=重新发布旧 revision，不覆写历史';

CREATE TABLE activity (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, title VARCHAR(200) NOT NULL, body_ciphertext LONGBLOB NULL,
    kind VARCHAR(24) NOT NULL COMMENT 'SIGNUP/PARTY/BOUNTY/CLOCK_IN/LOTTERY', capacity INT NOT NULL DEFAULT 0,
    waitlist_capacity INT NOT NULL DEFAULT 0, fee_minor BIGINT NOT NULL DEFAULT 0, currency CHAR(3) NOT NULL DEFAULT 'CNY',
    start_at DATETIME(6) NOT NULL, end_at DATETIME(6) NOT NULL, signup_deadline_at DATETIME(6) NULL,
    state VARCHAR(24) NOT NULL COMMENT 'DRAFT/OPEN/FULL/CLOSED/CANCELLED/SETTLED', version BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (id), KEY idx_activity_state (tenant_id, state, start_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE activity_signup (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, activity_id BINARY(16) NOT NULL, account_id BINARY(16) NOT NULL,
    state VARCHAR(24) NOT NULL COMMENT 'SIGNED/WAITLISTED/CHECKED_IN/ABSENT/CANCELLED', idempotency_key VARCHAR(128) NOT NULL,
    payment_order_id BINARY(16) NULL, signed_at DATETIME(6) NOT NULL, checked_in_at DATETIME(6) NULL, version BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (id), UNIQUE KEY uk_signup_idem (idempotency_key), UNIQUE KEY uk_signup (activity_id, account_id),
    KEY idx_signup_activity (activity_id, state)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：报名/候补/签到事实，名额收敛靠唯一键 + CAS';

CREATE TABLE lottery_draw (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, activity_id BINARY(16) NOT NULL, round INT NOT NULL,
    seed_hash CHAR(64) NOT NULL COMMENT '开奖前公开种子哈希，开奖后可验证', winner_json_ciphertext LONGBLOB NULL,
    drawn_at DATETIME(6) NULL, state VARCHAR(16) NOT NULL COMMENT 'SEALED/DRAWN/VOID', version BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (id), UNIQUE KEY uk_lottery_round (activity_id, round)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append-only 语义：抽奖不可原地重算';

CREATE TABLE party_group (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, activity_id BINARY(16) NULL, initiator_id BINARY(16) NOT NULL,
    capacity INT NOT NULL, state VARCHAR(24) NOT NULL COMMENT 'FORMING/CONFIRMED/DISBANDED/EXPIRED', confirm_deadline_at DATETIME(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 1, created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id), KEY idx_party_state (tenant_id, state, confirm_deadline_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：组局确认与过期由 worker 判定';

CREATE TABLE party_member (
    group_id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, account_id BINARY(16) NOT NULL,
    state VARCHAR(16) NOT NULL COMMENT 'PENDING/JOINED/LEFT/REJECTED', joined_at DATETIME(6) NOT NULL,
    PRIMARY KEY (group_id, account_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE clock_in_record (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, account_id BINARY(16) NOT NULL, activity_id BINARY(16) NULL,
    rule_code VARCHAR(48) NOT NULL, reward_score INT NOT NULL DEFAULT 0, idempotency_key VARCHAR(128) NOT NULL,
    rewarded_at DATETIME(6) NULL, created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id), UNIQUE KEY uk_clock_in (idempotency_key), KEY idx_clock_in_account (account_id, created_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：打卡与积分奖励幂等';

CREATE TABLE score_entry (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, account_id BINARY(16) NOT NULL, change_amount INT NOT NULL,
    balance_after INT NOT NULL, reason_code VARCHAR(48) NOT NULL, business_event_id VARCHAR(160) NOT NULL,
    reversal_of BINARY(16) NULL, created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id), UNIQUE KEY uk_score_event (business_event_id), KEY idx_score_account (account_id, created_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append-only：积分也是事实，冲销用反向记录';

CREATE TABLE course (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, code VARCHAR(48) NOT NULL, name VARCHAR(160) NOT NULL,
    teacher_id BINARY(16) NULL, credit DECIMAL(4,2) NULL, source VARCHAR(24) NOT NULL COMMENT 'MANUAL/REGISTRY_IMPORT',
    external_ref_ciphertext VARBINARY(512) NULL COMMENT '教务系统原始行密文，仅导入与争议用',
    version BIGINT NOT NULL DEFAULT 1, created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id), UNIQUE KEY uk_course_code (tenant_id, code), KEY idx_course_teacher (teacher_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE course_session (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, course_id BINARY(16) NOT NULL, weekday INT NOT NULL,
    start_slot INT NOT NULL, end_slot INT NOT NULL, week_parity VARCHAR(16) NOT NULL COMMENT 'ALL/ODD/EVEN',
    classroom VARCHAR(64) NULL, term_code VARCHAR(32) NOT NULL, semester_start_date DATE NOT NULL,
    PRIMARY KEY (id), KEY idx_session_course (course_id, weekday), KEY idx_session_term (tenant_id, term_code)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：单双周课表用 week_parity + semester_start_date 表达，不靠运行期猜';

CREATE TABLE course_material (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, course_id BINARY(16) NOT NULL, media_id BINARY(16) NOT NULL,
    uploader_id BINARY(16) NOT NULL, title VARCHAR(200) NOT NULL, created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id), KEY idx_material_course (course_id, created_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE teacher (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, display_name VARCHAR(64) NOT NULL, department VARCHAR(96) NULL,
    external_ref_ciphertext VARBINARY(512) NULL, created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id), KEY idx_teacher_tenant (tenant_id, display_name)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE course_rating (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, course_id BINARY(16) NOT NULL, account_id BINARY(16) NOT NULL,
    score DECIMAL(3,1) NOT NULL, comment_ciphertext LONGBLOB NULL, state VARCHAR(16) NOT NULL COMMENT 'PUBLISHED/HIDDEN/DELETED',
    created_at DATETIME(6) NOT NULL, version BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (id), UNIQUE KEY uk_rating (course_id, account_id), KEY idx_rating_course (course_id, state)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE question_bank_item (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, course_id BINARY(16) NULL, stem_ciphertext LONGBLOB NOT NULL,
    answer_ciphertext LONGBLOB NULL, kind VARCHAR(16) NOT NULL, difficulty INT NOT NULL DEFAULT 3,
    created_by BINARY(16) NOT NULL, created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id), KEY idx_question_course (course_id, kind)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：题库答案密文，防止未授权抓取';

CREATE TABLE moderation_queue_item (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, target_type VARCHAR(24) NOT NULL, target_id BINARY(16) NOT NULL,
    policy_code VARCHAR(48) NOT NULL, machine_decision VARCHAR(16) NOT NULL COMMENT 'PASS/REVIEW/BLOCK',
    reviewer_id BINARY(16) NULL, decision VARCHAR(16) NULL COMMENT 'APPROVE/REJECT/ESCALATE', decided_at DATETIME(6) NULL,
    reason VARCHAR(512) NULL, state VARCHAR(16) NOT NULL COMMENT 'OPEN/CLOSED', created_at DATETIME(6) NOT NULL, version BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (id), KEY idx_moderation_state (tenant_id, state, created_at), KEY idx_moderation_target (target_type, target_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：审核决策必须可追溯到具体审核人与时间';

CREATE TABLE ai_conversation (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, account_id BINARY(16) NOT NULL, title VARCHAR(200) NULL,
    school_context TINYINT(1) NOT NULL DEFAULT 1, state VARCHAR(16) NOT NULL COMMENT 'ACTIVE/ARCHIVED/DELETED',
    created_at DATETIME(6) NOT NULL, version BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (id), KEY idx_ai_conv_account (account_id, created_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：学校上下文开关决定能否检索校内内容';

CREATE TABLE ai_message (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, conversation_id BINARY(16) NOT NULL, role VARCHAR(16) NOT NULL,
    content_ciphertext LONGBLOB NOT NULL, usage_record_id BINARY(16) NULL, created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id), KEY idx_ai_msg_conv (conversation_id, created_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE ai_rag_citation (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, message_id BINARY(16) NOT NULL, content_id BINARY(16) NOT NULL,
    policy_version BIGINT NOT NULL COMMENT '引用生成时的策略版本，事后策略变更不得追溯隐藏已发出引用但必须可判定',
    excerpt_ciphertext LONGBLOB NULL, created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id), KEY idx_ai_cite_message (message_id), KEY idx_ai_cite_content (content_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：RAG 引用只能来自已授权内容';

CREATE TABLE ai_usage_record (
    id BINARY(16) NOT NULL, tenant_id BIGINT NOT NULL, account_id BINARY(16) NOT NULL, provider VARCHAR(32) NOT NULL,
    model VARCHAR(64) NOT NULL, prompt_tokens INT NOT NULL DEFAULT 0, completion_tokens INT NOT NULL DEFAULT 0,
    charged_minor BIGINT NOT NULL DEFAULT 0, currency CHAR(3) NOT NULL DEFAULT 'CNY',
    state VARCHAR(24) NOT NULL COMMENT 'CHARGED/FAILED_REFUNDED/REFUND_PENDING', business_event_id VARCHAR(160) NOT NULL,
    failure_reason VARCHAR(512) NULL, created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id), UNIQUE KEY uk_ai_usage_event (business_event_id), KEY idx_ai_usage_account (account_id, created_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：失败必须自动回补，回补走账本 SettlementCommand';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES
('board','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'platform','V7__community_operation_course_ai.sql'),
('board_moderator','TENANT_OWNED','tenant_id',NULL,0,NULL,2555,NULL,'platform','V7__community_operation_course_ai.sql'),
('topic','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'content','V7__community_operation_course_ai.sql'),
('content_topic','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'content','V7__community_operation_course_ai.sql'),
('announcement','TENANT_OWNED','tenant_id',NULL,0,'body_ciphertext',NULL,NULL,'platform','V7__community_operation_course_ai.sql'),
('ad_slot','TENANT_OWNED','tenant_id',NULL,0,'creative_ciphertext',NULL,NULL,'platform','V7__community_operation_course_ai.sql'),
('feedback_ticket','TENANT_OWNED','tenant_id',NULL,0,'detail_ciphertext,contact_ciphertext',730,NULL,'platform','V7__community_operation_course_ai.sql'),
('page_template','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'platform','V7__community_operation_course_ai.sql'),
('page_revision','TENANT_OWNED','tenant_id',NULL,1,'schema_ciphertext',2555,NULL,'platform','V7__community_operation_course_ai.sql'),
('page_release','TENANT_OWNED','tenant_id',NULL,0,'failure_reason',2555,NULL,'platform','V7__community_operation_course_ai.sql'),
('activity','TENANT_OWNED','tenant_id',NULL,0,'body_ciphertext',NULL,NULL,'platform','V7__community_operation_course_ai.sql'),
('activity_signup','TENANT_OWNED','tenant_id',NULL,0,NULL,2555,NULL,'platform','V7__community_operation_course_ai.sql'),
('lottery_draw','TENANT_OWNED','tenant_id',NULL,1,'winner_json_ciphertext',2555,NULL,'platform','V7__community_operation_course_ai.sql'),
('party_group','TENANT_OWNED','tenant_id',NULL,0,NULL,730,NULL,'platform','V7__community_operation_course_ai.sql'),
('party_member','TENANT_OWNED','tenant_id',NULL,0,NULL,730,NULL,'platform','V7__community_operation_course_ai.sql'),
('clock_in_record','TENANT_OWNED','tenant_id',NULL,0,NULL,730,NULL,'platform','V7__community_operation_course_ai.sql'),
('score_entry','TENANT_OWNED','tenant_id',NULL,1,NULL,2555,NULL,'money','V7__community_operation_course_ai.sql'),
('course','TENANT_OWNED','tenant_id',NULL,0,'external_ref_ciphertext',NULL,NULL,'platform','V7__community_operation_course_ai.sql'),
('course_session','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'platform','V7__community_operation_course_ai.sql'),
('course_material','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'platform','V7__community_operation_course_ai.sql'),
('teacher','TENANT_OWNED','tenant_id',NULL,0,'external_ref_ciphertext',NULL,NULL,'platform','V7__community_operation_course_ai.sql'),
('course_rating','TENANT_OWNED','tenant_id',NULL,0,'comment_ciphertext',NULL,NULL,'platform','V7__community_operation_course_ai.sql'),
('question_bank_item','TENANT_OWNED','tenant_id',NULL,0,'stem_ciphertext,answer_ciphertext',NULL,NULL,'platform','V7__community_operation_course_ai.sql'),
('moderation_queue_item','TENANT_OWNED','tenant_id',NULL,0,'reason',730,NULL,'platform','V7__community_operation_course_ai.sql'),
('ai_conversation','TENANT_OWNED','tenant_id',NULL,0,NULL,400,NULL,'platform','V7__community_operation_course_ai.sql'),
('ai_message','TENANT_OWNED','tenant_id',NULL,0,'content_ciphertext',400,NULL,'platform','V7__community_operation_course_ai.sql'),
('ai_rag_citation','TENANT_OWNED','tenant_id',NULL,0,'excerpt_ciphertext',730,NULL,'platform','V7__community_operation_course_ai.sql'),
('ai_usage_record','TENANT_OWNED','tenant_id',NULL,0,'failure_reason',730,NULL,'platform','V7__community_operation_course_ai.sql');
