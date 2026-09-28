-- MySQL dump 10.13  Distrib 8.4.11, for Linux (x86_64)
--
-- Host: localhost    Database: feige_campus_v2
-- ------------------------------------------------------
-- Server version	8.4.11

/*!40101 SET @OLD_CHARACTER_SET_CLIENT=@@CHARACTER_SET_CLIENT */;
/*!40101 SET @OLD_CHARACTER_SET_RESULTS=@@CHARACTER_SET_RESULTS */;
/*!40101 SET @OLD_COLLATION_CONNECTION=@@COLLATION_CONNECTION */;
/*!50503 SET NAMES utf8mb4 */;
/*!40103 SET @OLD_TIME_ZONE=@@TIME_ZONE */;
/*!40103 SET TIME_ZONE='+00:00' */;
/*!40014 SET @OLD_UNIQUE_CHECKS=@@UNIQUE_CHECKS, UNIQUE_CHECKS=0 */;
/*!40014 SET @OLD_FOREIGN_KEY_CHECKS=@@FOREIGN_KEY_CHECKS, FOREIGN_KEY_CHECKS=0 */;
/*!40101 SET @OLD_SQL_MODE=@@SQL_MODE, SQL_MODE='NO_AUTO_VALUE_ON_ZERO' */;
/*!40111 SET @OLD_SQL_NOTES=@@SQL_NOTES, SQL_NOTES=0 */;
SET @MYSQLDUMP_TEMP_LOG_BIN = @@SESSION.SQL_LOG_BIN;
SET @@SESSION.SQL_LOG_BIN= 0;

--
-- GTID state at the beginning of the backup 
--

SET @@GLOBAL.GTID_PURGED=/*!80000 '+'*/ 'd8c0302b-b552-11f1-b83e-9e7b39dcccd4:1-2492';

--
-- Table structure for table `access_policy_change`
--

DROP TABLE IF EXISTS `access_policy_change`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `access_policy_change` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `from_mode` varchar(32) NOT NULL,
  `to_mode` varchar(32) NOT NULL,
  `policy_version` bigint NOT NULL,
  `operator_id` binary(16) NOT NULL,
  `reason` varchar(512) NOT NULL,
  `changed_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_policy_change` (`tenant_id`,`policy_version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED append-only：策略版本必须可追溯，缓存失效与 ES 重建依据';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `access_policy_change`
--

LOCK TABLES `access_policy_change` WRITE;
/*!40000 ALTER TABLE `access_policy_change` DISABLE KEYS */;
/*!40000 ALTER TABLE `access_policy_change` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `account`
--

DROP TABLE IF EXISTS `account`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `account` (
  `id` binary(16) NOT NULL,
  `home_school_id` bigint DEFAULT NULL COMMENT '账号归属学校；不等于当前浏览租户',
  `status` varchar(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/DISABLED/DELETED',
  `display_name` varchar(64) NOT NULL,
  `phone_ciphertext` varbinary(512) DEFAULT NULL COMMENT '字段级加密，密文不出仓储层',
  `phone_hmac_index` char(64) DEFAULT NULL COMMENT 'HMAC-SHA256 十六进制，用于精确查找而非模糊查询',
  `password_version` bigint NOT NULL DEFAULT '1' COMMENT '改密即 +1，旧 token 立即失效',
  `tenant_version` bigint NOT NULL DEFAULT '1' COMMENT '学校关系版本，切校/撤权即 +1',
  `mfa_enabled` tinyint(1) NOT NULL DEFAULT '0',
  `mfa_secret_ref` varbinary(256) DEFAULT NULL COMMENT 'TOTP 密钥引用，明文密钥在 mfa_enrollment_ticket',
  `mfa_bound_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `last_login_at` datetime(6) DEFAULT NULL,
  `status_changed_by` binary(16) DEFAULT NULL COMMENT 'DISABLED/DELETED 必须能回答谁做的',
  `status_reason` varchar(512) DEFAULT NULL,
  `retention_until` datetime(6) DEFAULT NULL COMMENT '注销墓碑的保留截止；资金事实要能继续追溯',
  `version` bigint NOT NULL DEFAULT '1',
  `deleted_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `idx_account_phone_hmac` (`phone_hmac_index`),
  KEY `idx_account_home_school` (`home_school_id`),
  KEY `idx_account_mfa_ref` (`mfa_secret_ref`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='USER_OWNED：归属由 user_id/home_school 校验，不受客户端 schoolId 影响';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `account`
--

LOCK TABLES `account` WRITE;
/*!40000 ALTER TABLE `account` DISABLE KEYS */;
/*!40000 ALTER TABLE `account` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `activity`
--

DROP TABLE IF EXISTS `activity`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `activity` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `title` varchar(200) NOT NULL,
  `body_ciphertext` longblob,
  `kind` varchar(24) NOT NULL COMMENT 'SIGNUP/PARTY/BOUNTY/CLOCK_IN/LOTTERY',
  `capacity` int NOT NULL DEFAULT '0',
  `waitlist_capacity` int NOT NULL DEFAULT '0',
  `fee_minor` bigint NOT NULL DEFAULT '0',
  `currency` char(3) NOT NULL DEFAULT 'CNY',
  `start_at` datetime(6) NOT NULL,
  `end_at` datetime(6) NOT NULL,
  `signup_deadline_at` datetime(6) DEFAULT NULL,
  `state` varchar(24) NOT NULL COMMENT 'DRAFT/OPEN/FULL/CLOSED/CANCELLED/SETTLED',
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  KEY `idx_activity_state` (`tenant_id`,`state`,`start_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `activity`
--

LOCK TABLES `activity` WRITE;
/*!40000 ALTER TABLE `activity` DISABLE KEYS */;
/*!40000 ALTER TABLE `activity` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `activity_signup`
--

DROP TABLE IF EXISTS `activity_signup`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `activity_signup` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `activity_id` binary(16) NOT NULL,
  `account_id` binary(16) NOT NULL,
  `state` varchar(24) NOT NULL COMMENT 'SIGNED/WAITLISTED/CHECKED_IN/ABSENT/CANCELLED',
  `idempotency_key` varchar(128) NOT NULL,
  `payment_order_id` binary(16) DEFAULT NULL,
  `signed_at` datetime(6) NOT NULL,
  `checked_in_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_signup_idem` (`idempotency_key`),
  UNIQUE KEY `uk_signup` (`activity_id`,`account_id`),
  KEY `idx_signup_activity` (`activity_id`,`state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：报名/候补/签到事实，名额收敛靠唯一键 + CAS';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `activity_signup`
--

LOCK TABLES `activity_signup` WRITE;
/*!40000 ALTER TABLE `activity_signup` DISABLE KEYS */;
/*!40000 ALTER TABLE `activity_signup` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `ad_slot`
--

DROP TABLE IF EXISTS `ad_slot`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `ad_slot` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `placement` varchar(48) NOT NULL,
  `creative_ciphertext` longblob,
  `target_url` varchar(512) DEFAULT NULL,
  `start_at` datetime(6) NOT NULL,
  `end_at` datetime(6) NOT NULL,
  `impressions_cap` bigint DEFAULT NULL,
  `state` varchar(16) NOT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  KEY `idx_ad_slot` (`tenant_id`,`state`,`start_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `ad_slot`
--

LOCK TABLES `ad_slot` WRITE;
/*!40000 ALTER TABLE `ad_slot` DISABLE KEYS */;
/*!40000 ALTER TABLE `ad_slot` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `admin_export_job`
--

DROP TABLE IF EXISTS `admin_export_job`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `admin_export_job` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint DEFAULT NULL COMMENT 'NULL 仅平台管理员，且必须落 operation_audit',
  `requested_by` binary(16) NOT NULL,
  `scope` varchar(64) NOT NULL,
  `filter_ciphertext` longblob,
  `row_count` bigint DEFAULT NULL,
  `masked_columns` varchar(512) DEFAULT NULL COMMENT '导出必须登记被脱敏列，PII 门禁据此校验',
  `state` varchar(16) NOT NULL COMMENT 'PENDING/RUNNING/DONE/FAILED/EXPIRED',
  `download_url_expires_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `finished_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_export_state` (`state`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL：导出是跨校风险最高的读路径，必须留审计';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `admin_export_job`
--

LOCK TABLES `admin_export_job` WRITE;
/*!40000 ALTER TABLE `admin_export_job` DISABLE KEYS */;
/*!40000 ALTER TABLE `admin_export_job` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `ai_conversation`
--

DROP TABLE IF EXISTS `ai_conversation`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `ai_conversation` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `account_id` binary(16) NOT NULL,
  `title` varchar(200) DEFAULT NULL,
  `school_context` tinyint(1) NOT NULL DEFAULT '1',
  `state` varchar(16) NOT NULL COMMENT 'ACTIVE/ARCHIVED/DELETED',
  `created_at` datetime(6) NOT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  KEY `idx_ai_conv_account` (`account_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：学校上下文开关决定能否检索校内内容';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `ai_conversation`
--

LOCK TABLES `ai_conversation` WRITE;
/*!40000 ALTER TABLE `ai_conversation` DISABLE KEYS */;
/*!40000 ALTER TABLE `ai_conversation` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `ai_message`
--

DROP TABLE IF EXISTS `ai_message`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `ai_message` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `conversation_id` binary(16) NOT NULL,
  `role` varchar(16) NOT NULL,
  `content_ciphertext` longblob NOT NULL,
  `usage_record_id` binary(16) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_ai_msg_conv` (`conversation_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `ai_message`
--

LOCK TABLES `ai_message` WRITE;
/*!40000 ALTER TABLE `ai_message` DISABLE KEYS */;
/*!40000 ALTER TABLE `ai_message` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `ai_rag_citation`
--

DROP TABLE IF EXISTS `ai_rag_citation`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `ai_rag_citation` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `message_id` binary(16) NOT NULL,
  `content_id` binary(16) NOT NULL,
  `policy_version` bigint NOT NULL COMMENT '引用生成时的策略版本，事后策略变更不得追溯隐藏已发出引用但必须可判定',
  `excerpt_ciphertext` longblob,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_ai_cite_message` (`message_id`),
  KEY `idx_ai_cite_content` (`content_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：RAG 引用只能来自已授权内容';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `ai_rag_citation`
--

LOCK TABLES `ai_rag_citation` WRITE;
/*!40000 ALTER TABLE `ai_rag_citation` DISABLE KEYS */;
/*!40000 ALTER TABLE `ai_rag_citation` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `ai_usage_record`
--

DROP TABLE IF EXISTS `ai_usage_record`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `ai_usage_record` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `account_id` binary(16) NOT NULL,
  `provider` varchar(32) NOT NULL,
  `model` varchar(64) NOT NULL,
  `prompt_tokens` int NOT NULL DEFAULT '0',
  `completion_tokens` int NOT NULL DEFAULT '0',
  `charged_minor` bigint NOT NULL DEFAULT '0',
  `currency` char(3) NOT NULL DEFAULT 'CNY',
  `state` varchar(24) NOT NULL COMMENT 'CHARGED/FAILED_REFUNDED/REFUND_PENDING',
  `business_event_id` varchar(160) NOT NULL,
  `failure_reason` varchar(512) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `version` bigint NOT NULL DEFAULT '1' COMMENT '行版本号：CHARGED→REFUND_PENDING→FAILED_REFUNDED 状态迁移 CAS 用',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_usage_event` (`business_event_id`),
  KEY `idx_ai_usage_account` (`account_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：失败必须自动回补，回补走账本 SettlementCommand';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `ai_usage_record`
--

LOCK TABLES `ai_usage_record` WRITE;
/*!40000 ALTER TABLE `ai_usage_record` DISABLE KEYS */;
/*!40000 ALTER TABLE `ai_usage_record` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `announcement`
--

DROP TABLE IF EXISTS `announcement`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `announcement` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `title` varchar(200) NOT NULL,
  `body_ciphertext` longblob NOT NULL,
  `state` varchar(16) NOT NULL COMMENT 'DRAFT/PUBLISHED/EXPIRED/WITHDRAWN',
  `publish_at` datetime(6) DEFAULT NULL,
  `expire_at` datetime(6) DEFAULT NULL,
  `policy_version` bigint NOT NULL,
  `created_by` binary(16) NOT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_announcement_state` (`tenant_id`,`state`,`publish_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `announcement`
--

LOCK TABLES `announcement` WRITE;
/*!40000 ALTER TABLE `announcement` DISABLE KEYS */;
/*!40000 ALTER TABLE `announcement` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `arbitration_case`
--

DROP TABLE IF EXISTS `arbitration_case`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `arbitration_case` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `order_id` binary(16) NOT NULL,
  `order_kind` varchar(24) NOT NULL COMMENT 'SECONDHAND/ERRAND',
  `initiator_id` binary(16) NOT NULL,
  `state` varchar(24) NOT NULL COMMENT 'OPEN/AWAITING_EVIDENCE/ADJUDICATED/CLOSED',
  `claim` varchar(1024) NOT NULL,
  `evidence_json_ciphertext` longblob COMMENT '举证材料密文，PII 不得进日志',
  `ruling` varchar(24) DEFAULT NULL COMMENT 'CONTINUE/REFUND/PARTIAL_REFUND/RELEASE',
  `ruling_reason` varchar(1024) DEFAULT NULL,
  `adjudicator_id` binary(16) DEFAULT NULL,
  `adjudicated_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_arbitration_state` (`tenant_id`,`state`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `arbitration_case`
--

LOCK TABLES `arbitration_case` WRITE;
/*!40000 ALTER TABLE `arbitration_case` DISABLE KEYS */;
/*!40000 ALTER TABLE `arbitration_case` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `board`
--

DROP TABLE IF EXISTS `board`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `board` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `code` varchar(48) NOT NULL,
  `name` varchar(64) NOT NULL,
  `kind` varchar(24) NOT NULL COMMENT 'NORMAL/LOST_AND_FOUND/ERRAND/SECONDHAND/SCHOOL',
  `verified_only` tinyint(1) NOT NULL DEFAULT '0',
  `sort_order` int NOT NULL DEFAULT '0',
  `active` tinyint(1) NOT NULL DEFAULT '1',
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_board_code` (`tenant_id`,`code`),
  KEY `idx_board_active` (`tenant_id`,`active`,`sort_order`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `board`
--

LOCK TABLES `board` WRITE;
/*!40000 ALTER TABLE `board` DISABLE KEYS */;
/*!40000 ALTER TABLE `board` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `board_moderator`
--

DROP TABLE IF EXISTS `board_moderator`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `board_moderator` (
  `tenant_id` bigint NOT NULL,
  `board_id` binary(16) NOT NULL,
  `account_id` binary(16) NOT NULL,
  `granted_by` binary(16) NOT NULL,
  `granted_at` datetime(6) NOT NULL,
  `revoked_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`board_id`,`account_id`),
  KEY `idx_moderator_account` (`account_id`,`revoked_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：版主权限只在本校板块内生效';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `board_moderator`
--

LOCK TABLES `board_moderator` WRITE;
/*!40000 ALTER TABLE `board_moderator` DISABLE KEYS */;
/*!40000 ALTER TABLE `board_moderator` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `channel_statement_row`
--

DROP TABLE IF EXISTS `channel_statement_row`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `channel_statement_row` (
  `id` binary(16) NOT NULL,
  `channel` varchar(24) NOT NULL,
  `statement_date` date NOT NULL,
  `out_trade_no` varchar(64) NOT NULL,
  `channel_txn_id` varchar(128) NOT NULL,
  `amount_minor` bigint NOT NULL,
  `currency` char(3) NOT NULL,
  `imported_at` datetime(6) NOT NULL,
  `reconcile_state` varchar(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/MATCHED/DIFF',
  `merchant_id` varchar(64) DEFAULT NULL,
  `paid` tinyint(1) NOT NULL DEFAULT '1' COMMENT '账单行是否代表成功收款',
  `channel_notified_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_statement_row` (`channel`,`statement_date`,`out_trade_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL：每日渠道账单导入，对账第四方';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `channel_statement_row`
--

LOCK TABLES `channel_statement_row` WRITE;
/*!40000 ALTER TABLE `channel_statement_row` DISABLE KEYS */;
/*!40000 ALTER TABLE `channel_statement_row` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `clock_in_record`
--

DROP TABLE IF EXISTS `clock_in_record`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `clock_in_record` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `account_id` binary(16) NOT NULL,
  `activity_id` binary(16) DEFAULT NULL,
  `rule_code` varchar(48) NOT NULL,
  `reward_score` int NOT NULL DEFAULT '0',
  `idempotency_key` varchar(128) NOT NULL,
  `rewarded_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_clock_in` (`idempotency_key`),
  KEY `idx_clock_in_account` (`account_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：打卡与积分奖励幂等';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `clock_in_record`
--

LOCK TABLES `clock_in_record` WRITE;
/*!40000 ALTER TABLE `clock_in_record` DISABLE KEYS */;
/*!40000 ALTER TABLE `clock_in_record` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `commerce_command_claim`
--

DROP TABLE IF EXISTS `commerce_command_claim`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `commerce_command_claim` (
  `scoped_key` varchar(320) NOT NULL COMMENT 'actorId:action:Idempotency-Key 或 messageId 派生',
  `actor_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `action` varchar(64) NOT NULL,
  `result_id` binary(16) NOT NULL COMMENT '预生成的聚合 ID：抢占成功即可对外返回',
  `claimed_at` datetime(6) NOT NULL,
  `completed_at` datetime(6) DEFAULT NULL COMMENT 'NULL 表示执行中；abandon 只允许删未完成的行',
  PRIMARY KEY (`scoped_key`),
  KEY `idx_command_claim_tenant` (`tenant_id`,`claimed_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：幂等事实永久在库，重放返回首次 result_id';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `commerce_command_claim`
--

LOCK TABLES `commerce_command_claim` WRITE;
/*!40000 ALTER TABLE `commerce_command_claim` DISABLE KEYS */;
/*!40000 ALTER TABLE `commerce_command_claim` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `commerce_order_counter`
--

DROP TABLE IF EXISTS `commerce_order_counter`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `commerce_order_counter` (
  `tenant_id` bigint NOT NULL,
  `channel` varchar(16) NOT NULL COMMENT 'SECONDHAND/ERRAND',
  `next_value` bigint NOT NULL COMMENT '最近一次发出的序号；分配走 LAST_INSERT_ID 条件自增',
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`tenant_id`,`channel`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：发号器水位，禁 MAX+1 裸竞态';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `commerce_order_counter`
--

LOCK TABLES `commerce_order_counter` WRITE;
/*!40000 ALTER TABLE `commerce_order_counter` DISABLE KEYS */;
/*!40000 ALTER TABLE `commerce_order_counter` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `commerce_settlement_command`
--

DROP TABLE IF EXISTS `commerce_settlement_command`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `commerce_settlement_command` (
  `business_event_id` varchar(160) NOT NULL COMMENT '形如 <orderId>:ESCROW_RELEASE，唯一键即幂等',
  `tenant_id` bigint NOT NULL,
  `kind` varchar(32) NOT NULL COMMENT '仅限 ESCROW_RELEASE/ESCROW_REFUND/RIDER_EARNING/RIDER_DEBIT',
  `aggregate_type` varchar(32) NOT NULL,
  `aggregate_id` binary(16) NOT NULL,
  `payer_account_id` binary(16) DEFAULT NULL,
  `payee_account_id` binary(16) DEFAULT NULL,
  `amount_minor` bigint NOT NULL,
  `currency` char(3) NOT NULL,
  `state` varchar(16) NOT NULL COMMENT 'PENDING/APPLIED/REJECTED；REJECTED 可条件复位为 PENDING 重投',
  `reject_reason` varchar(256) DEFAULT NULL,
  `trace_id` varchar(64) DEFAULT NULL,
  `requested_at` datetime(6) NOT NULL,
  `applied_at` datetime(6) DEFAULT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`business_event_id`),
  KEY `idx_settlement_command_state` (`state`,`requested_at`),
  KEY `idx_settlement_command_aggregate` (`aggregate_type`,`aggregate_id`,`kind`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：交易域通向资金域的唯一出口的落点，资金侧 worker 异步受理';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `commerce_settlement_command`
--

LOCK TABLES `commerce_settlement_command` WRITE;
/*!40000 ALTER TABLE `commerce_settlement_command` DISABLE KEYS */;
/*!40000 ALTER TABLE `commerce_settlement_command` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `compensation_case`
--

DROP TABLE IF EXISTS `compensation_case`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `compensation_case` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `kind` varchar(32) NOT NULL COMMENT 'LEDGER_IMBALANCE/RECONCILIATION_DIFFERENCE/CHANNEL_LOST/CALLBACK_UNRESOLVED/SETTLEMENT_STUCK',
  `aggregate_type` varchar(32) NOT NULL,
  `aggregate_id` binary(16) NOT NULL,
  `amount_minor` bigint DEFAULT NULL,
  `currency` char(3) DEFAULT NULL,
  `detail_ciphertext` longblob NOT NULL COMMENT '差异快照密文，含四方比对结果',
  `state` varchar(24) NOT NULL COMMENT 'OPEN/IN_REVIEW/RESOLVED/REJECTED',
  `assignee_id` binary(16) DEFAULT NULL,
  `resolution_note` varchar(1024) DEFAULT NULL,
  `opened_at` datetime(6) NOT NULL,
  `closed_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `dedupe_key` varchar(196) DEFAULT NULL COMMENT '去重键 kind:subjectId',
  `opened_by` binary(16) DEFAULT NULL,
  `trace_id` varchar(64) DEFAULT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_compensation_dedupe` (`dedupe_key`),
  KEY `idx_compensation_state` (`state`,`opened_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='资金异常只能进补偿工单，禁止静默修正余额';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `compensation_case`
--

LOCK TABLES `compensation_case` WRITE;
/*!40000 ALTER TABLE `compensation_case` DISABLE KEYS */;
/*!40000 ALTER TABLE `compensation_case` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `content`
--

DROP TABLE IF EXISTS `content`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `content` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `author_id` binary(16) NOT NULL,
  `kind` varchar(24) NOT NULL COMMENT 'POST/LOST_AND_FOUND/DRAFT/ANNOUNCEMENT',
  `state` varchar(24) NOT NULL COMMENT 'DRAFT/PUBLISHED/UNDER_REVIEW/HIDDEN/DELETED/ARCHIVED',
  `board_id` binary(16) DEFAULT NULL,
  `title` varchar(200) DEFAULT NULL,
  `body_ciphertext` longblob COMMENT '正文密文；被策略拒绝时不得解密',
  `repost_note_ciphertext` longblob COMMENT '转发附言密文（AES-256-GCM，AAD 绑 content id）；来源 ContentRecord.repostNote',
  `lost_found_ciphertext` longblob COMMENT '失物招领事实 JSON 密文（orientation/itemCategory/description/locationBoardId/occurredAt/resolved*）；来源 LostAndFoundInfo',
  `lost_found_orientation` varchar(8) DEFAULT NULL COMMENT 'LOST/FOUND 明文维度（列表过滤用），细节在密文列',
  `review_reviewer_id` binary(16) DEFAULT NULL COMMENT '审核人；来源 ReviewRecord.reviewerId',
  `review_outcome` varchar(16) DEFAULT NULL COMMENT 'APPROVED/REJECTED；来源 ReviewRecord.outcome',
  `review_reviewed_at` datetime(6) DEFAULT NULL COMMENT '来源 ReviewRecord.reviewedAt',
  `review_reason` varchar(512) DEFAULT NULL COMMENT '审核原因（审计必填事实，照 content_report.detail 先例存明文）；来源 ReviewRecord.reason',
  `review_evidence_type` varchar(24) DEFAULT NULL COMMENT 'MANUAL/AUTO_MODEL/ADMIN_CONFIRMED；来源 ReviewRecord.evidenceType',
  `review_policy_version` bigint DEFAULT NULL COMMENT '审核时的策略版本；来源 ReviewRecord.policyVersion',
  `revision` bigint NOT NULL DEFAULT '1' COMMENT '编辑版本号：正文/媒体/话题每次编辑 +1；来源 ContentRecord.revision',
  `visibility` varchar(24) NOT NULL COMMENT 'PUBLIC/SCHOOL_ONLY/PRIVATE/FRIENDS_ONLY',
  `anonymous` tinyint(1) NOT NULL DEFAULT '0',
  `author_pseudonym_id` binary(16) DEFAULT NULL COMMENT '匿名对外稳定别名，绝不暴露真实 author_id',
  `author_verification` varchar(16) NOT NULL COMMENT '发布时固化的作者认证状态',
  `author_verification_school_id` bigint DEFAULT NULL,
  `policy_version` bigint NOT NULL COMMENT '发布时策略版本，immutable visibility snapshot',
  `reply_policy` varchar(16) NOT NULL DEFAULT 'ANYONE' COMMENT 'ANYONE/FOLLOWERS/VERIFIED/NONE',
  `pinned` tinyint(1) NOT NULL DEFAULT '0',
  `collapsed` tinyint(1) NOT NULL DEFAULT '0' COMMENT '举报联动折叠：只影响排序权重不改状态；来源 ContentRecord.collapsed',
  `repost_of` binary(16) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `published_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `deleted_at` datetime(6) DEFAULT NULL,
  `deleted_by` binary(16) DEFAULT NULL COMMENT '软删执行人：删除事实必须可追责；来源 ContentRecord.deletedBy',
  `submitted_at` datetime(6) DEFAULT NULL COMMENT '作者送审时刻（进入 UNDER_REVIEW 的事实时间）',
  PRIMARY KEY (`id`),
  KEY `idx_content_tenant_state` (`tenant_id`,`state`,`id`),
  KEY `idx_content_author` (`author_id`,`id`),
  KEY `idx_content_board` (`board_id`,`state`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：内容事实归属学校，不由请求参数覆盖';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `content`
--

LOCK TABLES `content` WRITE;
/*!40000 ALTER TABLE `content` DISABLE KEYS */;
/*!40000 ALTER TABLE `content` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `content_comment`
--

DROP TABLE IF EXISTS `content_comment`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `content_comment` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `content_id` binary(16) NOT NULL,
  `parent_id` binary(16) DEFAULT NULL COMMENT '楼中楼父评论',
  `root_id` binary(16) DEFAULT NULL,
  `author_id` binary(16) NOT NULL,
  `body_ciphertext` longblob NOT NULL,
  `anonymous` tinyint(1) NOT NULL DEFAULT '0',
  `author_pseudonym_id` binary(16) DEFAULT NULL,
  `author_verification` varchar(16) NOT NULL,
  `author_verification_school_id` bigint DEFAULT NULL,
  `policy_version` bigint NOT NULL,
  `state` varchar(16) NOT NULL COMMENT 'PUBLISHED/HIDDEN/DELETED',
  `reply_to_account_id` binary(16) DEFAULT NULL,
  `mention_ciphertext` longblob,
  `created_at` datetime(6) NOT NULL,
  `deleted_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  KEY `idx_comment_content` (`content_id`,`parent_id`,`id`),
  KEY `idx_comment_tenant` (`tenant_id`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：评论继承内容的访问快照，判定与正文一致';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `content_comment`
--

LOCK TABLES `content_comment` WRITE;
/*!40000 ALTER TABLE `content_comment` DISABLE KEYS */;
/*!40000 ALTER TABLE `content_comment` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `content_fact`
--

DROP TABLE IF EXISTS `content_fact`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `content_fact` (
  `fact_id` binary(16) NOT NULL COMMENT '事实自身 ID（PublicId/UUIDv7），不是计数器行',
  `tenant_id` bigint NOT NULL,
  `content_id` binary(16) NOT NULL,
  `actor_id` binary(16) NOT NULL COMMENT '匿名读者存稳定别名 ID，真实 userId 不进事实表',
  `kind` varchar(16) NOT NULL COMMENT 'VIEW/LIKE/COLLECT/REPOST/COMMENT/DENIED_READ/SHARE',
  `scoped_idempotency_key` varchar(160) NOT NULL COMMENT '(actor,kind,content) 作用域幂等键：并发重复提交第二条被本索引挡下',
  `counted` tinyint(1) NOT NULL DEFAULT '1' COMMENT '被策略拒绝的读取留痕记 0，不参与任何计数',
  `occurred_at` datetime(6) NOT NULL,
  PRIMARY KEY (`fact_id`),
  UNIQUE KEY `uk_content_fact_idempotency` (`scoped_idempotency_key`),
  KEY `idx_content_fact_tally` (`tenant_id`,`content_id`,`kind`,`counted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：计数一律由事实表推导，Redis 只做加速';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `content_fact`
--

LOCK TABLES `content_fact` WRITE;
/*!40000 ALTER TABLE `content_fact` DISABLE KEYS */;
/*!40000 ALTER TABLE `content_fact` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `content_media`
--

DROP TABLE IF EXISTS `content_media`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `content_media` (
  `content_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `media_id` binary(16) NOT NULL,
  `position` int NOT NULL,
  `media_kind` varchar(16) DEFAULT NULL COMMENT 'IMAGE/VIDEO/AUDIO/FILE；来源 MediaRef.Kind（重建 MediaRef 必需）',
  `size_bytes` bigint DEFAULT NULL COMMENT '来源 MediaRef.sizeBytes（聚合不变式要求为正）',
  `duration_seconds` int DEFAULT NULL COMMENT '音视频时长；来源 MediaRef.durationSeconds（音视频必填）',
  PRIMARY KEY (`content_id`,`media_id`),
  KEY `idx_content_media_tenant` (`tenant_id`,`content_id`),
  KEY `idx_content_media_media` (`media_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `content_media`
--

LOCK TABLES `content_media` WRITE;
/*!40000 ALTER TABLE `content_media` DISABLE KEYS */;
/*!40000 ALTER TABLE `content_media` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `content_notification_mirror`
--

DROP TABLE IF EXISTS `content_notification_mirror`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `content_notification_mirror` (
  `content_id` binary(16) NOT NULL,
  `policy_version` bigint NOT NULL COMMENT '镜像生成时的策略版本：evict(contentId, policyVersion) 按它精确定位',
  `tenant_id` bigint NOT NULL,
  `exposed_author_id` binary(16) NOT NULL COMMENT '公开作者标识：匿名时是稳定别名，绝不写真实 author_id',
  `status` varchar(24) NOT NULL COMMENT '镜像时的内容状态',
  `safe_preview` varchar(512) NOT NULL COMMENT '按最严格公开读者生成的预览；闸门生效时必须就是占位文案，正文永不进通知存储',
  `mirrored_at` datetime(6) NOT NULL,
  PRIMARY KEY (`content_id`,`policy_version`),
  KEY `idx_content_mirror_tenant` (`tenant_id`,`mirrored_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：内容侧镜像"存在一条新内容"，平台通知事实的输入，非收件人通知';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `content_notification_mirror`
--

LOCK TABLES `content_notification_mirror` WRITE;
/*!40000 ALTER TABLE `content_notification_mirror` DISABLE KEYS */;
/*!40000 ALTER TABLE `content_notification_mirror` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `content_reaction`
--

DROP TABLE IF EXISTS `content_reaction`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `content_reaction` (
  `tenant_id` bigint NOT NULL,
  `account_id` binary(16) NOT NULL,
  `target_type` varchar(16) NOT NULL COMMENT 'CONTENT/COMMENT',
  `target_id` binary(16) NOT NULL,
  `kind` varchar(16) NOT NULL COMMENT 'LIKE/FAVORITE/REPOST/THANKS',
  `idempotency_key` varchar(128) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `revoked_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`idempotency_key`),
  UNIQUE KEY `uk_reaction` (`account_id`,`target_type`,`target_id`,`kind`),
  KEY `idx_reaction_target` (`target_type`,`target_id`,`kind`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：反应事实表，计数由事实派生，不做读改写';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `content_reaction`
--

LOCK TABLES `content_reaction` WRITE;
/*!40000 ALTER TABLE `content_reaction` DISABLE KEYS */;
/*!40000 ALTER TABLE `content_reaction` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `content_report`
--

DROP TABLE IF EXISTS `content_report`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `content_report` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `reporter_id` binary(16) NOT NULL,
  `target_type` varchar(16) NOT NULL,
  `target_id` binary(16) NOT NULL,
  `reason_code` varchar(32) NOT NULL,
  `detail` varchar(1024) DEFAULT NULL,
  `state` varchar(16) NOT NULL COMMENT 'OPEN/UPHELD/REJECTED',
  `handler_id` binary(16) DEFAULT NULL,
  `handled_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_report_reporter` (`reporter_id`,`target_type`,`target_id`),
  UNIQUE KEY `uk_content_report_dedup` (`reporter_id`,`target_type`,`target_id`,`reason_code`),
  KEY `idx_report_state` (`tenant_id`,`state`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `content_report`
--

LOCK TABLES `content_report` WRITE;
/*!40000 ALTER TABLE `content_report` DISABLE KEYS */;
/*!40000 ALTER TABLE `content_report` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `content_topic`
--

DROP TABLE IF EXISTS `content_topic`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `content_topic` (
  `tenant_id` bigint NOT NULL,
  `content_id` binary(16) NOT NULL,
  `topic_id` binary(16) NOT NULL,
  PRIMARY KEY (`content_id`,`topic_id`),
  KEY `idx_content_topic` (`topic_id`,`content_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `content_topic`
--

LOCK TABLES `content_topic` WRITE;
/*!40000 ALTER TABLE `content_topic` DISABLE KEYS */;
/*!40000 ALTER TABLE `content_topic` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `conversation`
--

DROP TABLE IF EXISTS `conversation`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `conversation` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL COMMENT '会话以发起方租户登记，跨校会话必须显式授权',
  `participant_a` binary(16) NOT NULL,
  `participant_b` binary(16) NOT NULL,
  `last_message_id` binary(16) DEFAULT NULL,
  `last_message_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_conversation_pair` (`participant_a`,`participant_b`),
  KEY `idx_conversation_tenant` (`tenant_id`,`last_message_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `conversation`
--

LOCK TABLES `conversation` WRITE;
/*!40000 ALTER TABLE `conversation` DISABLE KEYS */;
/*!40000 ALTER TABLE `conversation` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `course`
--

DROP TABLE IF EXISTS `course`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `course` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `code` varchar(48) NOT NULL,
  `name` varchar(160) NOT NULL,
  `teacher_id` binary(16) DEFAULT NULL,
  `credit` decimal(4,2) DEFAULT NULL,
  `source` varchar(24) NOT NULL COMMENT 'MANUAL/REGISTRY_IMPORT',
  `external_ref_ciphertext` varbinary(512) DEFAULT NULL COMMENT '教务系统原始行密文，仅导入与争议用',
  `version` bigint NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_course_code` (`tenant_id`,`code`),
  KEY `idx_course_teacher` (`teacher_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `course`
--

LOCK TABLES `course` WRITE;
/*!40000 ALTER TABLE `course` DISABLE KEYS */;
/*!40000 ALTER TABLE `course` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `course_material`
--

DROP TABLE IF EXISTS `course_material`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `course_material` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `course_id` binary(16) NOT NULL,
  `media_id` binary(16) NOT NULL,
  `uploader_id` binary(16) NOT NULL,
  `title` varchar(200) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_material_course` (`course_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `course_material`
--

LOCK TABLES `course_material` WRITE;
/*!40000 ALTER TABLE `course_material` DISABLE KEYS */;
/*!40000 ALTER TABLE `course_material` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `course_rating`
--

DROP TABLE IF EXISTS `course_rating`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `course_rating` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `course_id` binary(16) NOT NULL,
  `account_id` binary(16) NOT NULL,
  `score` decimal(3,1) NOT NULL,
  `comment_ciphertext` longblob,
  `state` varchar(16) NOT NULL COMMENT 'PUBLISHED/HIDDEN/DELETED',
  `created_at` datetime(6) NOT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `snapshot_policy_version` bigint NOT NULL DEFAULT '1' COMMENT '评价写入时固化的学校策略版本（immutable visibility snapshot）',
  `snapshot_author_verification` varchar(16) DEFAULT NULL COMMENT '快照：作者认证状态（UNVERIFIED/PENDING/VERIFIED/...）',
  `snapshot_author_verification_school_id` bigint DEFAULT NULL COMMENT '快照：作者认证所属学校',
  `snapshot_anonymous` tinyint(1) NOT NULL DEFAULT '0' COMMENT '快照：是否匿名发布',
  `snapshot_pseudonym_id` binary(16) DEFAULT NULL COMMENT '快照：匿名对外稳定别名',
  `snapshot_visibility` varchar(16) NOT NULL DEFAULT 'SCHOOL_ONLY' COMMENT '快照：PUBLIC/SCHOOL_ONLY/PRIVATE/FRIENDS_ONLY',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_rating` (`course_id`,`account_id`),
  KEY `idx_rating_course` (`course_id`,`state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `course_rating`
--

LOCK TABLES `course_rating` WRITE;
/*!40000 ALTER TABLE `course_rating` DISABLE KEYS */;
/*!40000 ALTER TABLE `course_rating` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `course_session`
--

DROP TABLE IF EXISTS `course_session`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `course_session` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `course_id` binary(16) NOT NULL,
  `weekday` int NOT NULL,
  `start_slot` int NOT NULL,
  `end_slot` int NOT NULL,
  `week_parity` varchar(16) NOT NULL COMMENT 'ALL/ODD/EVEN',
  `classroom` varchar(64) DEFAULT NULL,
  `term_code` varchar(32) NOT NULL,
  `semester_start_date` date NOT NULL,
  `batch_key` varchar(64) DEFAULT NULL COMMENT '教务导入批次幂等键；replaceTerm 以它判重放',
  `imported_at` datetime(6) DEFAULT NULL COMMENT '导入时刻',
  `superseded_at` datetime(6) DEFAULT NULL COMMENT '被替换转入历史的时刻；NULL = 当前生效批次。历史行永不删除',
  PRIMARY KEY (`id`),
  KEY `idx_session_course` (`course_id`,`weekday`),
  KEY `idx_session_term` (`tenant_id`,`term_code`),
  KEY `idx_session_term_batch` (`tenant_id`,`term_code`,`superseded_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：单双周课表用 week_parity + semester_start_date 表达，不靠运行期猜';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `course_session`
--

LOCK TABLES `course_session` WRITE;
/*!40000 ALTER TABLE `course_session` DISABLE KEYS */;
/*!40000 ALTER TABLE `course_session` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `credential`
--

DROP TABLE IF EXISTS `credential`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `credential` (
  `account_id` binary(16) NOT NULL,
  `id` binary(16) NOT NULL COMMENT '聚合标识；Account 侧靠 JOIN 取回，不另存冗余列',
  `identifier_ciphertext` varbinary(1024) NOT NULL COMMENT '登录标识密文（AES-256-GCM，AAD 绑 account_id）',
  `identifier_hmac` char(64) NOT NULL COMMENT 'HMAC 索引：同标识全局唯一',
  `kind` varchar(24) NOT NULL COMMENT 'PASSWORD/TOTP/OAUTH',
  `digest` varbinary(256) NOT NULL COMMENT 'BCrypt 摘要，禁止进入日志与契约',
  `password_version` bigint NOT NULL DEFAULT '1',
  `last_used_at` datetime(6) DEFAULT NULL,
  `rotated_by` binary(16) DEFAULT NULL COMMENT '代客旋转凭据的管理员；本人改密也记本人',
  `created_at` datetime(6) DEFAULT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `rotated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`account_id`,`kind`),
  UNIQUE KEY `uk_credential_id` (`id`),
  UNIQUE KEY `uk_credential_identifier` (`identifier_hmac`),
  KEY `idx_credential_account` (`account_id`),
  CONSTRAINT `fk_credential_account` FOREIGN KEY (`account_id`) REFERENCES `account` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='USER_OWNED append-friendly：只增改摘要，不存明文';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `credential`
--

LOCK TABLES `credential` WRITE;
/*!40000 ALTER TABLE `credential` DISABLE KEYS */;
/*!40000 ALTER TABLE `credential` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `cross_tenant_analytics_view`
--

DROP TABLE IF EXISTS `cross_tenant_analytics_view`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `cross_tenant_analytics_view` (
  `id` binary(16) NOT NULL,
  `metric_date` date NOT NULL,
  `tenant_id` bigint NOT NULL COMMENT '被聚合的学校，显式列而非收窄条件',
  `metric` varchar(48) NOT NULL,
  `value` decimal(20,4) NOT NULL,
  `refreshed_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cross_view` (`metric_date`,`tenant_id`,`metric`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='CROSS_TENANT_READ_MODEL：只读，专用查询接口 + 显式授权';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `cross_tenant_analytics_view`
--

LOCK TABLES `cross_tenant_analytics_view` WRITE;
/*!40000 ALTER TABLE `cross_tenant_analytics_view` DISABLE KEYS */;
/*!40000 ALTER TABLE `cross_tenant_analytics_view` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `dead_letter_event`
--

DROP TABLE IF EXISTS `dead_letter_event`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `dead_letter_event` (
  `id` binary(16) NOT NULL,
  `source_table` varchar(32) NOT NULL COMMENT 'OUTBOX/INBOX/MQ',
  `event_id` char(36) NOT NULL,
  `event_type` varchar(64) NOT NULL,
  `consumer_group` varchar(64) DEFAULT NULL,
  `payload_ciphertext` longblob NOT NULL,
  `error_class` varchar(128) NOT NULL,
  `error_message` varchar(1024) NOT NULL,
  `attempts` int NOT NULL,
  `first_failed_at` datetime(6) NOT NULL,
  `state` varchar(16) NOT NULL COMMENT 'OPEN/REPLAYING/RESOLVED/ABANDONED',
  `replayed_by` binary(16) DEFAULT NULL COMMENT '资金事件重放必须人工授权',
  `replayed_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_dlq_state` (`state`,`first_failed_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL：死信不得静默丢弃';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `dead_letter_event`
--

LOCK TABLES `dead_letter_event` WRITE;
/*!40000 ALTER TABLE `dead_letter_event` DISABLE KEYS */;
/*!40000 ALTER TABLE `dead_letter_event` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `device_session`
--

DROP TABLE IF EXISTS `device_session`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `device_session` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `account_id` binary(16) NOT NULL,
  `device_id` varchar(128) DEFAULT NULL COMMENT '客户端生成的设备标识；与指纹一起决定会话可信度',
  `device_label` varchar(64) DEFAULT NULL,
  `tenant_version` bigint NOT NULL DEFAULT '1',
  `generation` int NOT NULL DEFAULT '1' COMMENT '轮换代数：0 是族根',
  `status` varchar(24) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/REVOKED/EXPIRED；revoked_at 只记时刻，判定看本列',
  `absolute_expires_at` datetime(6) DEFAULT NULL COMMENT '绝对上限：轮换不得无限延长会话寿命',
  `last_used_at` datetime(6) DEFAULT NULL,
  `revoked_by` binary(16) DEFAULT NULL,
  `device_fingerprint` varchar(128) NOT NULL,
  `refresh_token_hash` char(64) NOT NULL COMMENT '只存 SHA-256，明文仅签发时返回一次',
  `parent_session_id` binary(16) DEFAULT NULL COMMENT '轮换链，用于重放检测后撤销整族',
  `family_id` binary(16) NOT NULL COMMENT '同一条登录族；重放时整族撤销',
  `client_minimum_version` varchar(32) DEFAULT NULL COMMENT '强更判定用',
  `issued_at` datetime(6) NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `rotated_at` datetime(6) DEFAULT NULL,
  `revoked_at` datetime(6) DEFAULT NULL,
  `revoke_reason` varchar(64) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_session_refresh` (`refresh_token_hash`),
  KEY `idx_session_family` (`family_id`),
  KEY `idx_session_account` (`tenant_id`,`account_id`),
  KEY `idx_session_device` (`account_id`,`device_id`),
  KEY `idx_session_status` (`status`,`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：Refresh Token 轮换与重放吊销的事实表';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `device_session`
--

LOCK TABLES `device_session` WRITE;
/*!40000 ALTER TABLE `device_session` DISABLE KEYS */;
/*!40000 ALTER TABLE `device_session` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `direct_message`
--

DROP TABLE IF EXISTS `direct_message`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `direct_message` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `conversation_id` binary(16) NOT NULL,
  `sender_id` binary(16) NOT NULL,
  `body_ciphertext` longblob NOT NULL,
  `quoted_content_id` binary(16) DEFAULT NULL COMMENT '被引用内容；投递前必须对收件人重新过访问判定',
  `media_id` binary(16) DEFAULT NULL,
  `client_message_id` varchar(191) NOT NULL COMMENT '服务端作用域幂等键（会话+发送者+客户端键），弱网重试不产生第二条事实',
  `delivered_at` datetime(6) DEFAULT NULL,
  `read_at` datetime(6) DEFAULT NULL,
  `recalled_at` datetime(6) DEFAULT NULL COMMENT '撤回只标记可见性，事实与审计保留',
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_message_client` (`conversation_id`,`sender_id`,`client_message_id`),
  KEY `idx_message_conversation` (`conversation_id`,`id`),
  KEY `idx_message_scope` (`client_message_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `direct_message`
--

LOCK TABLES `direct_message` WRITE;
/*!40000 ALTER TABLE `direct_message` DISABLE KEYS */;
/*!40000 ALTER TABLE `direct_message` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `durable_job`
--

DROP TABLE IF EXISTS `durable_job`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `durable_job` (
  `id` binary(16) NOT NULL,
  `job_type` varchar(64) NOT NULL COMMENT 'GATEWAY_CHARGE/SETTLEMENT_APPLY/REFUND_SUBMIT/LEDGER_VERIFY/ES_REBUILD/AUTO_RECEIVE/TIMEOUT_CLOSE/ROTATION_AUDIT',
  `business_key` varchar(190) NOT NULL COMMENT '同一业务动作只有一个任务；唯一键即幂等',
  `tenant_id` bigint DEFAULT NULL,
  `payload_ciphertext` longblob,
  `state` varchar(16) NOT NULL COMMENT 'READY/RUNNING/RETRY/SUCCEEDED/FAILED/BLOCKED',
  `run_after` datetime(6) NOT NULL,
  `attempts` int NOT NULL DEFAULT '0',
  `max_attempts` int NOT NULL DEFAULT '8',
  `cursor_value` varchar(190) DEFAULT NULL COMMENT '游标式批处理断点',
  `batch_size` int NOT NULL DEFAULT '200',
  `lease_owner` varchar(64) DEFAULT NULL,
  `lease_until` datetime(6) DEFAULT NULL,
  `timeout_seconds` int NOT NULL DEFAULT '60',
  `last_error` varchar(1024) DEFAULT NULL,
  `trace_id` varchar(64) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `finished_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `params_json` text COMMENT '任务参数 JSON（IMPORT/RECONCILE 类：渠道/商户号/账单日）；聚合型任务为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_job_business_key` (`job_type`,`business_key`),
  KEY `idx_job_ready` (`state`,`run_after`),
  KEY `idx_job_lease` (`lease_until`,`state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL：所有外部调用与批处理的任务化入口，替代 afterCommit';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `durable_job`
--

LOCK TABLES `durable_job` WRITE;
/*!40000 ALTER TABLE `durable_job` DISABLE KEYS */;
/*!40000 ALTER TABLE `durable_job` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `entitlement_grant`
--

DROP TABLE IF EXISTS `entitlement_grant`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `entitlement_grant` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `account_id` binary(16) NOT NULL,
  `kind` varchar(24) NOT NULL COMMENT 'AI_TOKEN/SCORE/PRIVILEGE',
  `granted_minor` bigint NOT NULL,
  `consumed_minor` bigint NOT NULL DEFAULT '0',
  `business_event_id` varchar(160) NOT NULL,
  `source_type` varchar(24) NOT NULL,
  `source_id` binary(16) NOT NULL,
  `expires_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_entitlement_event` (`business_event_id`),
  KEY `idx_entitlement_account` (`account_id`,`kind`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='AI Token 与积分发放/回收的粒度幂等键';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `entitlement_grant`
--

LOCK TABLES `entitlement_grant` WRITE;
/*!40000 ALTER TABLE `entitlement_grant` DISABLE KEYS */;
/*!40000 ALTER TABLE `entitlement_grant` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `errand_order`
--

DROP TABLE IF EXISTS `errand_order`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `errand_order` (
  `id` binary(16) NOT NULL,
  `order_no` varchar(64) NOT NULL COMMENT '对外可读订单号',
  `campus_id` binary(16) NOT NULL COMMENT '订单所属校园',
  `required_rider_tier` int NOT NULL DEFAULT '1',
  `distance_meters` int NOT NULL DEFAULT '0',
  `service_window_start` datetime(6) NOT NULL,
  `service_window_end` datetime(6) NOT NULL,
  `pickup_point` varchar(255) NOT NULL,
  `deliver_to_point` varchar(255) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `requester_id` binary(16) NOT NULL,
  `rider_id` binary(16) DEFAULT NULL,
  `service_type` varchar(32) NOT NULL COMMENT 'DELIVERY/QUEUE/PROXY_BUY/OTHER',
  `fee_minor` bigint NOT NULL,
  `paid_minor` bigint NOT NULL DEFAULT '0',
  `refunded_minor` bigint NOT NULL DEFAULT '0',
  `payer_account_id` binary(16) DEFAULT NULL,
  `holding_account_id` binary(16) DEFAULT NULL,
  `currency` char(3) NOT NULL DEFAULT 'CNY',
  `rider_income_minor` bigint NOT NULL DEFAULT '0',
  `rider_debit_minor` bigint DEFAULT NULL COMMENT '骑手违约扣回金额；NULL 表示未声明违约',
  `platform_fee_minor` bigint NOT NULL DEFAULT '0',
  `order_state` varchar(24) NOT NULL COMMENT 'CREATED/PAID/ACCEPTED/PICKED_UP/DELIVERED/COMPLETED/CANCELLED/EXPIRED',
  `payment_state` varchar(24) NOT NULL COMMENT 'UNPAID/PAID/REFUNDED_PARTIAL/REFUNDED_FULL',
  `settlement_state` varchar(32) NOT NULL COMMENT 'NOT_SETTLED/SETTLEMENT_REQUESTED/SETTLED/SETTLEMENT_FAILED',
  `pickup_code` varbinary(256) DEFAULT NULL COMMENT '取货码密文',
  `accept_deadline_at` datetime(6) DEFAULT NULL,
  `paid_at` datetime(6) DEFAULT NULL COMMENT '付款时间戳；NULL 表示尚未付款或历史行无此事实',
  `accepted_at` datetime(6) DEFAULT NULL,
  `picked_up_at` datetime(6) DEFAULT NULL,
  `delivered_at` datetime(6) DEFAULT NULL,
  `completed_at` datetime(6) DEFAULT NULL,
  `cancelled_at` datetime(6) DEFAULT NULL,
  `due_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_errand_order_no` (`tenant_id`,`order_no`),
  KEY `idx_errand_open` (`tenant_id`,`order_state`,`created_at`),
  KEY `idx_errand_rider` (`rider_id`,`order_state`),
  KEY `idx_errand_deadline` (`accept_deadline_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `errand_order`
--

LOCK TABLES `errand_order` WRITE;
/*!40000 ALTER TABLE `errand_order` DISABLE KEYS */;
/*!40000 ALTER TABLE `errand_order` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `errand_rider_document`
--

DROP TABLE IF EXISTS `errand_rider_document`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `errand_rider_document` (
  `account_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `doc_type` varchar(16) NOT NULL COMMENT 'STUDENT_CARD/ID_CARD/HEALTH_CODE/VEHICLE_LICENSE',
  `media_id` binary(16) NOT NULL COMMENT '材料本体的媒体对象 ID；本表只存引用',
  `state` varchar(16) NOT NULL COMMENT 'SUBMITTED/WITHDRAWN',
  `submitted_at` datetime(6) NOT NULL,
  `withdrawn_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`account_id`,`doc_type`),
  KEY `idx_rider_document_tenant` (`tenant_id`,`state`,`doc_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：骑手自助提交的资质材料引用；PK 保证同一类型一条当前记录';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `errand_rider_document`
--

LOCK TABLES `errand_rider_document` WRITE;
/*!40000 ALTER TABLE `errand_rider_document` DISABLE KEYS */;
/*!40000 ALTER TABLE `errand_rider_document` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `errand_rider_profile`
--

DROP TABLE IF EXISTS `errand_rider_profile`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `errand_rider_profile` (
  `account_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `qualification_level` varchar(16) NOT NULL COMMENT 'BASIC/VERIFIED/PRO',
  `service_areas` varchar(1300) DEFAULT NULL COMMENT '自助服务区域 CSV，最多 20 项、每项 ≤64 字；NULL = 从未设置',
  `vehicle_type` varchar(16) DEFAULT NULL COMMENT '自助出行方式：ON_FOOT/BICYCLE/ELECTRIC/CAR；NULL = 未选择',
  `online` tinyint(1) NOT NULL DEFAULT '0' COMMENT '骑手自助在线开关；与平台侧 suspended_until 无关',
  `terms_version` varchar(32) DEFAULT NULL COMMENT '骑手本人接受的跑腿服务条款版本（自助写入，平台侧不改写）',
  `self_updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '自助半区最后一次写入时刻（UTC，应用层显式写入）',
  `allowed_zone` varchar(64) DEFAULT NULL,
  `active_from` time DEFAULT NULL,
  `active_to` time DEFAULT NULL,
  `approved_at` datetime(6) DEFAULT NULL,
  `approved_by` binary(16) DEFAULT NULL,
  `suspended_until` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`account_id`),
  KEY `idx_rider_tenant` (`tenant_id`,`qualification_level`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：骑手资质与接单时段；余额只在 money_ledger 里';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `errand_rider_profile`
--

LOCK TABLES `errand_rider_profile` WRITE;
/*!40000 ALTER TABLE `errand_rider_profile` DISABLE KEYS */;
/*!40000 ALTER TABLE `errand_rider_profile` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `errand_settlement_fact`
--

DROP TABLE IF EXISTS `errand_settlement_fact`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `errand_settlement_fact` (
  `order_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `settlement_type` varchar(32) NOT NULL COMMENT 'RIDER_EARNING/RIDER_DEBIT',
  `business_event_id` varchar(160) NOT NULL,
  `amount_minor` bigint NOT NULL,
  `currency` char(3) NOT NULL,
  `requested_at` datetime(6) NOT NULL,
  `completed_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`order_id`,`settlement_type`),
  UNIQUE KEY `uk_errand_settlement_event` (`business_event_id`),
  KEY `idx_errand_settlement_tenant` (`tenant_id`,`requested_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED append-only：(order_id, settlement_type) 唯一键防重复入账';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `errand_settlement_fact`
--

LOCK TABLES `errand_settlement_fact` WRITE;
/*!40000 ALTER TABLE `errand_settlement_fact` DISABLE KEYS */;
/*!40000 ALTER TABLE `errand_settlement_fact` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `event_replay_request`
--

DROP TABLE IF EXISTS `event_replay_request`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `event_replay_request` (
  `id` binary(16) NOT NULL,
  `scope_kind` varchar(24) NOT NULL COMMENT 'EVENT_ID/AGGREGATE/TENANT/TIME_RANGE',
  `scope_criterion` varchar(512) NOT NULL,
  `dry_run` tinyint(1) NOT NULL DEFAULT '1',
  `money_event` tinyint(1) NOT NULL DEFAULT '0' COMMENT '资金事件必须人工授权才能非 dry-run',
  `applicant_id` binary(16) NOT NULL,
  `approver_id` binary(16) DEFAULT NULL,
  `state` varchar(16) NOT NULL COMMENT 'REQUESTED/APPROVED/RUNNING/DONE/REJECTED',
  `created_at` datetime(6) NOT NULL,
  `finished_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_replay_state` (`state`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL：重放必须显式授权并留痕';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `event_replay_request`
--

LOCK TABLES `event_replay_request` WRITE;
/*!40000 ALTER TABLE `event_replay_request` DISABLE KEYS */;
/*!40000 ALTER TABLE `event_replay_request` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `favorite_folder`
--

DROP TABLE IF EXISTS `favorite_folder`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `favorite_folder` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `account_id` binary(16) NOT NULL,
  `name` varchar(64) NOT NULL,
  `visibility` varchar(16) NOT NULL DEFAULT 'PRIVATE' COMMENT 'PRIVATE/PUBLIC',
  `created_at` datetime(6) NOT NULL,
  `deleted_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  KEY `idx_folder_account` (`account_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `favorite_folder`
--

LOCK TABLES `favorite_folder` WRITE;
/*!40000 ALTER TABLE `favorite_folder` DISABLE KEYS */;
/*!40000 ALTER TABLE `favorite_folder` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `favorite_item`
--

DROP TABLE IF EXISTS `favorite_item`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `favorite_item` (
  `folder_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `content_id` binary(16) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`folder_id`,`content_id`),
  KEY `idx_favorite_tenant` (`tenant_id`,`folder_id`),
  KEY `idx_favorite_content` (`content_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `favorite_item`
--

LOCK TABLES `favorite_item` WRITE;
/*!40000 ALTER TABLE `favorite_item` DISABLE KEYS */;
/*!40000 ALTER TABLE `favorite_item` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `feed_rank_bucket`
--

DROP TABLE IF EXISTS `feed_rank_bucket`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `feed_rank_bucket` (
  `tenant_id` bigint NOT NULL,
  `bucket` varchar(24) NOT NULL COMMENT 'HOT/NEW/FOLLOWING/BOARD',
  `bucket_key` varchar(64) NOT NULL,
  `content_id` binary(16) NOT NULL,
  `score` bigint NOT NULL,
  `policy_version` bigint NOT NULL,
  `refreshed_at` datetime(6) NOT NULL,
  PRIMARY KEY (`tenant_id`,`bucket`,`bucket_key`,`content_id`),
  KEY `idx_feed_score` (`tenant_id`,`bucket`,`bucket_key`,`score`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：首页榜单读模型，key 必含 policyVersion + viewerVerificationClass';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `feed_rank_bucket`
--

LOCK TABLES `feed_rank_bucket` WRITE;
/*!40000 ALTER TABLE `feed_rank_bucket` DISABLE KEYS */;
/*!40000 ALTER TABLE `feed_rank_bucket` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `feedback_ticket`
--

DROP TABLE IF EXISTS `feedback_ticket`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `feedback_ticket` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `account_id` binary(16) DEFAULT NULL,
  `kind` varchar(32) NOT NULL,
  `detail_ciphertext` longblob NOT NULL,
  `contact_ciphertext` varbinary(512) DEFAULT NULL,
  `state` varchar(16) NOT NULL COMMENT 'OPEN/HANDLING/CLOSED',
  `handler_id` binary(16) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `closed_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  KEY `idx_feedback_state` (`tenant_id`,`state`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `feedback_ticket`
--

LOCK TABLES `feedback_ticket` WRITE;
/*!40000 ALTER TABLE `feedback_ticket` DISABLE KEYS */;
/*!40000 ALTER TABLE `feedback_ticket` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `flyway_schema_history`
--

DROP TABLE IF EXISTS `flyway_schema_history`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `flyway_schema_history` (
  `installed_rank` int NOT NULL,
  `version` varchar(50) DEFAULT NULL,
  `description` varchar(200) NOT NULL,
  `type` varchar(20) NOT NULL,
  `script` varchar(1000) NOT NULL,
  `checksum` int DEFAULT NULL,
  `installed_by` varchar(100) NOT NULL,
  `installed_on` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `execution_time` int NOT NULL,
  `success` tinyint(1) NOT NULL,
  PRIMARY KEY (`installed_rank`),
  KEY `flyway_schema_history_s_idx` (`success`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `flyway_schema_history`
--

LOCK TABLES `flyway_schema_history` WRITE;
/*!40000 ALTER TABLE `flyway_schema_history` DISABLE KEYS */;
INSERT INTO `flyway_schema_history` VALUES (1,'1','v2 baseline','SQL','V1__v2_baseline.sql',1881774292,'feige_v2_app','2026-09-21 00:34:17',1364,1),(2,'2','v2 money and audit','SQL','V2__v2_money_and_audit.sql',-1303348722,'feige_v2_app','2026-09-21 00:34:18',703,1),(3,'3','schema catalog','SQL','V3__schema_catalog.sql',890502588,'feige_v2_app','2026-09-21 00:34:18',41,1),(4,'4','historical id map','SQL','V4__historical_id_map.sql',-1916609558,'feige_v2_app','2026-09-21 00:34:18',172,1),(5,'5','outbox inbox jobs','SQL','V5__outbox_inbox_jobs.sql',178118148,'feige_v2_app','2026-09-21 00:34:18',367,1),(6,'6','search and read models','SQL','V6__search_and_read_models.sql',1759660808,'feige_v2_app','2026-09-21 00:34:19',307,1),(7,'7','community operation course ai','SQL','V7__community_operation_course_ai.sql',-649772837,'feige_v2_app','2026-09-21 00:34:20',1199,1),(8,'8','identity runtime facts','SQL','V8__identity_runtime_facts.sql',1880236236,'feige_v2_app','2026-09-21 00:34:20',215,1),(9,'9','identity persistence columns','SQL','V9__identity_persistence_columns.sql',875448210,'feige_v2_app','2026-09-21 00:34:21',583,1),(10,'10','school domain suffix','SQL','V10__school_domain_suffix.sql',-232147676,'feige_v2_app','2026-09-21 00:34:21',75,1),(11,'11','school version column','SQL','V11__school_version_column.sql',-1788197542,'feige_v2_app','2026-09-21 00:34:21',71,1),(12,'12','content facts shares mirror','SQL','V12__content_facts_shares_mirror.sql',-169460545,'feige_v2_app','2026-09-21 00:34:21',309,1),(13,'13','social port alignment','SQL','V13__social_port_alignment.sql',-1871632987,'feige_v2_app','2026-09-21 00:34:22',189,1),(14,'14','commerce state machine persistence','SQL','V14__commerce_state_machine_persistence.sql',-1096689296,'feige_v2_app','2026-09-21 00:34:22',528,1),(15,'15','money adapter columns','SQL','V15__money_adapter_columns.sql',1685973421,'feige_v2_app','2026-09-21 00:34:23',768,1),(16,'16','platform adapter cas columns','SQL','V16__platform_adapter_cas_columns.sql',1741307406,'feige_v2_app','2026-09-21 00:34:23',213,1),(17,'17','platform adapter fact columns','SQL','V17__platform_adapter_fact_columns.sql',-835006514,'feige_v2_app','2026-09-21 00:34:23',288,1),(18,'18','commerce listing and rider self service','SQL','V18__commerce_listing_and_rider_self_service.sql',1060553440,'feige_v2_app','2026-09-21 00:34:24',138,1),(19,'19','profile privacy settings','SQL','V19__profile_privacy_settings.sql',1716189613,'feige_v2_app','2026-09-21 00:34:24',34,1),(20,'20','money job params and checkout params','SQL','V20__money_job_params_and_checkout_params.sql',-119623151,'feige_v2_app','2026-09-21 00:34:24',138,1),(21,'21','errand order paid at','SQL','V21__errand_order_paid_at.sql',481837227,'feige_v2_app','2026-09-21 00:34:24',71,1),(22,'22','content submitted at','SQL','V22__content_submitted_at.sql',1085558900,'feige_v2_app','2026-09-21 00:34:24',61,1),(23,'23','payment biz ref','SQL','V23__payment_biz_ref.sql',-2085101976,'feige_v2_app','2026-09-21 00:34:24',65,1);
/*!40000 ALTER TABLE `flyway_schema_history` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `follow_fact`
--

DROP TABLE IF EXISTS `follow_fact`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `follow_fact` (
  `tenant_id` bigint NOT NULL,
  `follower_id` binary(16) NOT NULL,
  `followee_id` binary(16) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `revoked_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`follower_id`,`followee_id`),
  KEY `idx_follow_followee` (`followee_id`,`revoked_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `follow_fact`
--

LOCK TABLES `follow_fact` WRITE;
/*!40000 ALTER TABLE `follow_fact` DISABLE KEYS */;
/*!40000 ALTER TABLE `follow_fact` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `historical_id_map`
--

DROP TABLE IF EXISTS `historical_id_map`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `historical_id_map` (
  `source_system` varchar(32) NOT NULL,
  `source_type` varchar(48) NOT NULL COMMENT 'user/content/order/pay_record/...',
  `source_id` varchar(64) NOT NULL COMMENT '旧系统主键，仅作为映射输入',
  `v2_id` binary(16) NOT NULL,
  `v2_tenant_id` bigint DEFAULT NULL,
  `row_checksum` char(64) NOT NULL COMMENT '逐行内容 checksum，用于导入后比对',
  `batch_id` binary(16) NOT NULL,
  `mapped_at` datetime(6) NOT NULL,
  PRIMARY KEY (`source_system`,`source_type`,`source_id`),
  UNIQUE KEY `uk_history_v2_id` (`v2_id`),
  KEY `idx_history_batch` (`batch_id`,`source_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL append-only：仅供审计与争议核验，禁止在线查询依赖';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `historical_id_map`
--

LOCK TABLES `historical_id_map` WRITE;
/*!40000 ALTER TABLE `historical_id_map` DISABLE KEYS */;
/*!40000 ALTER TABLE `historical_id_map` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `idempotency_record`
--

DROP TABLE IF EXISTS `idempotency_record`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `idempotency_record` (
  `scoped_key` varchar(320) NOT NULL COMMENT 'actorId:action:Idempotency-Key',
  `request_hash` char(64) NOT NULL COMMENT '同一键不同请求体必须拒绝（IDEMPOTENT_KEY_REUSED）',
  `response_snapshot_ciphertext` longblob COMMENT '首次结果快照，重放时原样返回',
  `created_at` datetime(6) NOT NULL,
  `expires_at` datetime(6) DEFAULT NULL,
  `actor_id` binary(16) DEFAULT NULL,
  `request_digest_ciphertext` longblob COMMENT '请求体指纹原文密文（AAD 绑 scoped_key）',
  `completed_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`scoped_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='数据库为永久事实，Redis 只做热点加速';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `idempotency_record`
--

LOCK TABLES `idempotency_record` WRITE;
/*!40000 ALTER TABLE `idempotency_record` DISABLE KEYS */;
/*!40000 ALTER TABLE `idempotency_record` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `import_batch`
--

DROP TABLE IF EXISTS `import_batch`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `import_batch` (
  `id` binary(16) NOT NULL,
  `source_system` varchar(32) NOT NULL COMMENT '固定 v1_legacy；未来归档源必须新增取值',
  `snapshot_checksum` char(64) NOT NULL COMMENT '源快照文件级 SHA-256',
  `binlog_position` varchar(128) DEFAULT NULL COMMENT '冻结写入时的 GTID/binlog 位点',
  `frozen_at` datetime(6) DEFAULT NULL,
  `state` varchar(24) NOT NULL COMMENT 'PRECHECK/RUNNING/VERIFYING/SUCCEEDED/FAILED/ROLLED_BACK',
  `operator_id` binary(16) NOT NULL,
  `started_at` datetime(6) NOT NULL,
  `finished_at` datetime(6) DEFAULT NULL,
  `notes` varchar(1024) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_import_batch_state` (`state`,`started_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL：导入批次只追加，失败批次不得覆盖重跑，必须新开批次';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `import_batch`
--

LOCK TABLES `import_batch` WRITE;
/*!40000 ALTER TABLE `import_batch` DISABLE KEYS */;
/*!40000 ALTER TABLE `import_batch` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `import_table_checkpoint`
--

DROP TABLE IF EXISTS `import_table_checkpoint`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `import_table_checkpoint` (
  `batch_id` binary(16) NOT NULL,
  `table_name` varchar(64) NOT NULL,
  `phase` varchar(16) NOT NULL COMMENT 'EXPORT/TRANSFORM/LOAD/INDEX',
  `last_source_key` varchar(128) DEFAULT NULL COMMENT '可暂停批处理的游标',
  `rows_expected` bigint DEFAULT NULL,
  `rows_loaded` bigint NOT NULL DEFAULT '0',
  `state` varchar(16) NOT NULL COMMENT 'PENDING/RUNNING/DONE/FAILED',
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`batch_id`,`table_name`,`phase`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL：ETL 断点续跑游标，不含业务事实';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `import_table_checkpoint`
--

LOCK TABLES `import_table_checkpoint` WRITE;
/*!40000 ALTER TABLE `import_table_checkpoint` DISABLE KEYS */;
/*!40000 ALTER TABLE `import_table_checkpoint` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `import_variance`
--

DROP TABLE IF EXISTS `import_variance`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `import_variance` (
  `id` binary(16) NOT NULL,
  `batch_id` binary(16) NOT NULL,
  `table_name` varchar(64) NOT NULL,
  `kind` varchar(32) NOT NULL COMMENT 'ROW_COUNT/PK_MAPPING/AMOUNT_SUM/LEDGER_BALANCE/STATUS_DIST/PII_MASK/ORPHAN/FK',
  `expected_value` varchar(128) NOT NULL,
  `actual_value` varchar(128) NOT NULL,
  `reason` varchar(1024) NOT NULL,
  `owner` varchar(64) NOT NULL,
  `state` varchar(16) NOT NULL COMMENT 'OPEN/SIGNED_OFF/BLOCKING',
  `signoff_actor_id` binary(16) DEFAULT NULL,
  `signoff_at` datetime(6) DEFAULT NULL,
  `opened_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_variance_batch` (`batch_id`,`state`,`kind`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL append-only：任一差异未关闭不得切换；禁止带病切换';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `import_variance`
--

LOCK TABLES `import_variance` WRITE;
/*!40000 ALTER TABLE `import_variance` DISABLE KEYS */;
/*!40000 ALTER TABLE `import_variance` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `inbox_event`
--

DROP TABLE IF EXISTS `inbox_event`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `inbox_event` (
  `event_id` char(36) NOT NULL,
  `consumer_group` varchar(64) NOT NULL,
  `event_type` varchar(64) NOT NULL,
  `aggregate_type` varchar(48) NOT NULL,
  `aggregate_id` varchar(64) NOT NULL,
  `payload_hash` char(64) NOT NULL COMMENT '同 eventId 不同 payload 必须告警（重放被篡改）',
  `state` varchar(16) NOT NULL COMMENT 'RECEIVED/PROCESSED/FAILED',
  `first_seen_at` datetime(6) NOT NULL,
  `processed_at` datetime(6) DEFAULT NULL,
  `attempts` int NOT NULL DEFAULT '0',
  `result_summary` varchar(512) DEFAULT NULL,
  `trace_id` varchar(64) DEFAULT NULL,
  PRIMARY KEY (`event_id`,`consumer_group`),
  KEY `idx_inbox_state` (`state`,`first_seen_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL：消费幂等永久事实，禁止业务字段拼接 message id';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `inbox_event`
--

LOCK TABLES `inbox_event` WRITE;
/*!40000 ALTER TABLE `inbox_event` DISABLE KEYS */;
/*!40000 ALTER TABLE `inbox_event` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `job_run_history`
--

DROP TABLE IF EXISTS `job_run_history`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `job_run_history` (
  `id` binary(16) NOT NULL,
  `job_id` binary(16) NOT NULL,
  `runner` varchar(64) NOT NULL,
  `outcome` varchar(16) NOT NULL COMMENT 'SUCCEEDED/FAILED/TIMEOUT/RETRYING',
  `duration_ms` bigint NOT NULL,
  `rows_processed` int NOT NULL DEFAULT '0',
  `error_class` varchar(128) DEFAULT NULL,
  `started_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_job_history` (`job_id`,`started_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL append-only：任务失败可审计，不得静默降级';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `job_run_history`
--

LOCK TABLES `job_run_history` WRITE;
/*!40000 ALTER TABLE `job_run_history` DISABLE KEYS */;
/*!40000 ALTER TABLE `job_run_history` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `ledger_account`
--

DROP TABLE IF EXISTS `ledger_account`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `ledger_account` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint DEFAULT NULL COMMENT '平台级账户（担保池/收入户）为空，登记为 GLOBAL',
  `kind` varchar(32) NOT NULL COMMENT 'USER_WALLET/PLATFORM_ESCROW/PLATFORM_REVENUE/RIDER_EARNING/REFUND_SUSPENSE/AI_TOKEN/SCORE/VIP_LIABILITY',
  `owner_id` binary(16) DEFAULT NULL,
  `currency` char(3) NOT NULL DEFAULT 'CNY',
  `balance_minor` bigint NOT NULL DEFAULT '0' COMMENT '分录派生的物化余额，与分录同事务更新',
  `frozen_minor` bigint NOT NULL DEFAULT '0',
  `version` bigint NOT NULL DEFAULT '1',
  `frozen` tinyint(1) NOT NULL DEFAULT '0' COMMENT '账户级冻结（风控/争议）',
  `opened_at` datetime(6) NOT NULL,
  `account_nature` varchar(16) NOT NULL DEFAULT 'LIABILITY' COMMENT '账户性质：ASSET/LIABILITY/REVENUE',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ledger_account` (`kind`,`owner_id`,`currency`),
  KEY `idx_ledger_account_tenant` (`tenant_id`,`kind`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='账户主数据：余额是派生值，事实只在 money_ledger_entry';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `ledger_account`
--

LOCK TABLES `ledger_account` WRITE;
/*!40000 ALTER TABLE `ledger_account` DISABLE KEYS */;
/*!40000 ALTER TABLE `ledger_account` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `logistics_event`
--

DROP TABLE IF EXISTS `logistics_event`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `logistics_event` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `order_id` binary(16) NOT NULL,
  `provider` varchar(32) NOT NULL,
  `tracking_no_ciphertext` varbinary(512) DEFAULT NULL,
  `event_code` varchar(32) NOT NULL,
  `occurred_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_logistics_order` (`order_id`,`occurred_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED append-only';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `logistics_event`
--

LOCK TABLES `logistics_event` WRITE;
/*!40000 ALTER TABLE `logistics_event` DISABLE KEYS */;
/*!40000 ALTER TABLE `logistics_event` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `lottery_draw`
--

DROP TABLE IF EXISTS `lottery_draw`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `lottery_draw` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `activity_id` binary(16) NOT NULL,
  `round` int NOT NULL,
  `seed_hash` char(64) NOT NULL COMMENT '开奖前公开种子哈希，开奖后可验证',
  `winner_json_ciphertext` longblob,
  `drawn_at` datetime(6) DEFAULT NULL,
  `state` varchar(16) NOT NULL COMMENT 'SEALED/DRAWN/VOID',
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_lottery_round` (`activity_id`,`round`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED append-only 语义：抽奖不可原地重算';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `lottery_draw`
--

LOCK TABLES `lottery_draw` WRITE;
/*!40000 ALTER TABLE `lottery_draw` DISABLE KEYS */;
/*!40000 ALTER TABLE `lottery_draw` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `media_object`
--

DROP TABLE IF EXISTS `media_object`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `media_object` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `owner_id` binary(16) NOT NULL,
  `object_key` varchar(512) NOT NULL,
  `mime_type` varchar(64) NOT NULL,
  `byte_size` bigint NOT NULL,
  `sha256` char(64) NOT NULL,
  `magic_sniffed` varchar(64) NOT NULL COMMENT '服务端魔数结果，用于拒绝伪装扩展名',
  `moderation_state` varchar(24) NOT NULL COMMENT 'PENDING/APPROVED/REJECTED',
  `quarantine` tinyint(1) NOT NULL DEFAULT '0',
  `retention_until` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `deleted_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_media_object_key` (`object_key`),
  KEY `idx_media_owner` (`tenant_id`,`owner_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `media_object`
--

LOCK TABLES `media_object` WRITE;
/*!40000 ALTER TABLE `media_object` DISABLE KEYS */;
/*!40000 ALTER TABLE `media_object` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `mfa_enrollment_ticket`
--

DROP TABLE IF EXISTS `mfa_enrollment_ticket`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `mfa_enrollment_ticket` (
  `secret_ref` varbinary(256) NOT NULL COMMENT '密钥引用；明文共享密钥只存在于 secret_ciphertext',
  `account_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `secret_ciphertext` longblob NOT NULL COMMENT 'AES-256-GCM 加密的 TOTP 共享密钥，AAD 绑定 secret_ref',
  `provisioning_uri_digest` char(64) NOT NULL COMMENT 'URI 含共享密钥，等价口令，只存摘要',
  `state` varchar(16) NOT NULL COMMENT 'PENDING/CONFIRMED/EXPIRED/INVALIDATED',
  `created_at` datetime(6) NOT NULL,
  `expires_at` datetime(6) NOT NULL COMMENT '仅约束 PENDING 票据；CONFIRMED 后密钥长期有效，直到被 INVALIDATED',
  `confirmed_at` datetime(6) DEFAULT NULL,
  `last_used_code_hash` char(64) DEFAULT NULL COMMENT '重放保护：同一时间步的码只能用一次',
  `invalidated_reason` varchar(128) DEFAULT NULL,
  PRIMARY KEY (`secret_ref`),
  KEY `idx_mfa_account` (`account_id`,`state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `mfa_enrollment_ticket`
--

LOCK TABLES `mfa_enrollment_ticket` WRITE;
/*!40000 ALTER TABLE `mfa_enrollment_ticket` DISABLE KEYS */;
/*!40000 ALTER TABLE `mfa_enrollment_ticket` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `moderation_queue_item`
--

DROP TABLE IF EXISTS `moderation_queue_item`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `moderation_queue_item` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `target_type` varchar(24) NOT NULL,
  `target_id` binary(16) NOT NULL,
  `policy_code` varchar(48) NOT NULL,
  `machine_decision` varchar(16) NOT NULL COMMENT 'PASS/REVIEW/BLOCK',
  `reviewer_id` binary(16) DEFAULT NULL,
  `decision` varchar(16) DEFAULT NULL COMMENT 'APPROVE/REJECT/ESCALATE',
  `decided_at` datetime(6) DEFAULT NULL,
  `reason` varchar(512) DEFAULT NULL,
  `state` varchar(16) NOT NULL COMMENT 'OPEN/CLOSED',
  `escalation_depth` int NOT NULL DEFAULT '0' COMMENT '升级次数；升级链最多一层，重启后必须可见',
  `created_at` datetime(6) NOT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `open_dedup_key` varchar(160) GENERATED ALWAYS AS (if((`state` = _utf8mb4'OPEN'),concat(`target_type`,_utf8mb4':',hex(`target_id`),_utf8mb4':',`policy_code`),NULL)) STORED COMMENT 'OPEN 去重键：仅 OPEN 行非 NULL（唯一索引不约束 NULL，结案后可再次送审）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_moderation_open` (`open_dedup_key`),
  KEY `idx_moderation_state` (`tenant_id`,`state`,`created_at`),
  KEY `idx_moderation_target` (`target_type`,`target_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：审核决策必须可追溯到具体审核人与时间';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `moderation_queue_item`
--

LOCK TABLES `moderation_queue_item` WRITE;
/*!40000 ALTER TABLE `moderation_queue_item` DISABLE KEYS */;
/*!40000 ALTER TABLE `moderation_queue_item` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `money_ledger_entry`
--

DROP TABLE IF EXISTS `money_ledger_entry`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `money_ledger_entry` (
  `id` binary(16) NOT NULL,
  `business_event_id` varchar(160) NOT NULL COMMENT '幂等键：重复投递不得产生第二条分录',
  `account_id` binary(16) NOT NULL,
  `direction` varchar(8) NOT NULL COMMENT 'DEBIT/CREDIT',
  `amount_minor` bigint NOT NULL COMMENT '恒为正，方向由 direction 表达',
  `currency` char(3) NOT NULL,
  `balance_after` bigint NOT NULL COMMENT '必须等于上一条 balance_after 与本条 delta',
  `source_type` varchar(32) NOT NULL COMMENT 'PAYMENT/REFUND/SETTLEMENT/WITHDRAWAL/TOP_UP/TIP/AI/SCORE/VIP/REVERSAL',
  `source_id` binary(16) NOT NULL,
  `reversal_of` binary(16) DEFAULT NULL COMMENT '反向分录指向被冲销分录；账本永不删改',
  `tenant_id` bigint DEFAULT NULL,
  `operator_id` binary(16) DEFAULT NULL,
  `trace_id` varchar(64) DEFAULT NULL,
  `occurred_at` datetime(6) NOT NULL,
  `slot` varchar(16) NOT NULL DEFAULT 'AVAILABLE' COMMENT '余额槽位：AVAILABLE/FROZEN',
  `sequence_no` int NOT NULL DEFAULT '0' COMMENT '同一业务事件内的腿序号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ledger_business_event` (`business_event_id`,`account_id`,`direction`),
  KEY `idx_ledger_account_time` (`account_id`,`occurred_at`),
  KEY `idx_ledger_source` (`source_type`,`source_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='append-only 资金事实';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `money_ledger_entry`
--

LOCK TABLES `money_ledger_entry` WRITE;
/*!40000 ALTER TABLE `money_ledger_entry` DISABLE KEYS */;
/*!40000 ALTER TABLE `money_ledger_entry` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `notification`
--

DROP TABLE IF EXISTS `notification`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `notification` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `recipient_id` binary(16) NOT NULL,
  `dedupe_key` varchar(160) NOT NULL COMMENT 'actorId+action+targetId，不同操作者不得被合并',
  `event_id` varchar(160) DEFAULT NULL COMMENT '稳定事件 ID（Inbox 去重），同一事件扇出多行共享',
  `kind` varchar(32) NOT NULL,
  `actor_id` binary(16) DEFAULT NULL COMMENT '操作者；SYSTEM 通知为 NULL',
  `content_id` binary(16) DEFAULT NULL COMMENT '评论类通知追溯的内容；其余为 NULL',
  `exposed_actor_id` binary(16) DEFAULT NULL COMMENT '对外展示的操作者标识（匿名时为别名）',
  `title_ciphertext` longblob,
  `body_ciphertext` longblob COMMENT '正文必须已过内容访问判定后才写入',
  `masked` tinyint(1) NOT NULL DEFAULT '0',
  `target_type` varchar(24) DEFAULT NULL,
  `target_id` binary(16) DEFAULT NULL,
  `read_at` datetime(6) DEFAULT NULL,
  `delivered_channels` varchar(64) DEFAULT NULL COMMENT '已成功投递的渠道（CSV，如 WEBSOCKET,PUSH）；markDelivered 回执，与用户已读 read_at 无关',
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_notification_dedupe` (`recipient_id`,`dedupe_key`),
  KEY `idx_notification_recipient` (`recipient_id`,`created_at`),
  KEY `idx_notification_event` (`event_id`),
  KEY `idx_notification_scope` (`dedupe_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `notification`
--

LOCK TABLES `notification` WRITE;
/*!40000 ALTER TABLE `notification` DISABLE KEYS */;
/*!40000 ALTER TABLE `notification` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `notification_preference`
--

DROP TABLE IF EXISTS `notification_preference`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `notification_preference` (
  `account_id` binary(16) NOT NULL,
  `tenant_id` bigint DEFAULT NULL COMMENT '注册归属审计；USER_OWNED 一律按归属列 account_id 收窄，本列不参与租户拦截',
  `muted_kinds` varchar(512) DEFAULT NULL COMMENT '已退订的通知类型 CSV；NULL/空 = 全部接收',
  `quiet_start` time DEFAULT NULL COMMENT '免打扰开始（含），用户本地时区',
  `quiet_end` time DEFAULT NULL COMMENT '免打扰结束（不含）；start > end 表示跨零点',
  `quiet_zone` varchar(32) NOT NULL DEFAULT 'UTC' COMMENT '免打扰判定时区，绝不允许按服务器时区判定',
  `sms_disabled` tinyint(1) NOT NULL DEFAULT '0',
  `push_disabled` tinyint(1) NOT NULL DEFAULT '0',
  `push_token_ciphertext` varbinary(512) DEFAULT NULL COMMENT '设备通道 token 密文；缺失表示推送渠道不可用，调用方降级',
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`account_id`),
  KEY `idx_preference_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='USER_OWNED：退订与免打扰的用户级事实；缺失行 = 未配置 = 全部渠道默认开启';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `notification_preference`
--

LOCK TABLES `notification_preference` WRITE;
/*!40000 ALTER TABLE `notification_preference` DISABLE KEYS */;
/*!40000 ALTER TABLE `notification_preference` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `operation_audit`
--

DROP TABLE IF EXISTS `operation_audit`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `operation_audit` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `actor_id` binary(16) NOT NULL,
  `actor_role` varchar(32) NOT NULL,
  `action` varchar(64) NOT NULL,
  `target_type` varchar(32) NOT NULL,
  `target_id` varchar(64) DEFAULT NULL COMMENT '被操作对象标识：UUIDv7 或稳定编码（如 school:100），审计必须能原样回放',
  `before_summary_ciphertext` longblob,
  `after_summary_ciphertext` longblob,
  `reason` varchar(1024) DEFAULT NULL,
  `approval_ref` varchar(128) DEFAULT NULL,
  `trace_id` varchar(64) DEFAULT NULL,
  `ip_prefix` varchar(64) DEFAULT NULL COMMENT '只存 /24 前缀，PII 不落全 IP',
  `occurred_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_audit_actor` (`actor_id`,`occurred_at`),
  KEY `idx_audit_target` (`target_type`,`target_id`,`occurred_at`),
  KEY `idx_audit_tenant` (`tenant_id`,`occurred_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='append-only：管理端强制动作（退款/放款/封禁/审核）必须可查询';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `operation_audit`
--

LOCK TABLES `operation_audit` WRITE;
/*!40000 ALTER TABLE `operation_audit` DISABLE KEYS */;
/*!40000 ALTER TABLE `operation_audit` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `outbox_event`
--

DROP TABLE IF EXISTS `outbox_event`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `outbox_event` (
  `id` binary(16) NOT NULL,
  `event_id` char(36) NOT NULL COMMENT 'UUIDv7 字符串，消费者幂等键',
  `event_type` varchar(64) NOT NULL,
  `event_version` int NOT NULL,
  `aggregate_type` varchar(48) NOT NULL,
  `aggregate_id` varchar(64) NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `trace_id` varchar(64) DEFAULT NULL,
  `producer` varchar(32) NOT NULL,
  `queue_name` varchar(64) NOT NULL COMMENT '按 EventKind.category 路由，资金队列独立',
  `priority` varchar(16) NOT NULL COMMENT 'CRITICAL/HIGH/NORMAL/LOW',
  `payload_ciphertext` longblob NOT NULL COMMENT '事件负载密文，PII 不得进 MQ 明文',
  `payload_hash` char(64) NOT NULL,
  `status` varchar(16) NOT NULL COMMENT 'PENDING/PUBLISHING/PUBLISHED/FAILED/DEAD',
  `attempts` int NOT NULL DEFAULT '0',
  `next_retry_at` datetime(6) NOT NULL,
  `lease_owner` varchar(64) DEFAULT NULL,
  `lease_until` datetime(6) DEFAULT NULL,
  `last_error` varchar(1024) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `published_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_outbox_event_id` (`event_id`),
  KEY `idx_outbox_ready` (`status`,`next_retry_at`,`priority`),
  KEY `idx_outbox_aggregate` (`aggregate_type`,`aggregate_id`,`created_at`),
  KEY `idx_outbox_lease` (`lease_until`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL：与业务事实同事务；租约 + 指数退避 + 死信';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `outbox_event`
--

LOCK TABLES `outbox_event` WRITE;
/*!40000 ALTER TABLE `outbox_event` DISABLE KEYS */;
/*!40000 ALTER TABLE `outbox_event` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `page_release`
--

DROP TABLE IF EXISTS `page_release`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `page_release` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `template_id` binary(16) NOT NULL,
  `revision` int NOT NULL,
  `state` varchar(24) NOT NULL COMMENT 'PENDING/RENDERING/PUBLISHED/FAILED/ROLLED_BACK',
  `published_by` binary(16) NOT NULL,
  `published_at` datetime(6) DEFAULT NULL,
  `failure_reason` varchar(1024) DEFAULT NULL,
  `rollback_of` binary(16) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_page_release` (`template_id`,`state`,`published_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：发布走 Outbox，恢复=重新发布旧 revision，不覆写历史';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `page_release`
--

LOCK TABLES `page_release` WRITE;
/*!40000 ALTER TABLE `page_release` DISABLE KEYS */;
/*!40000 ALTER TABLE `page_release` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `page_revision`
--

DROP TABLE IF EXISTS `page_revision`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `page_revision` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `template_id` binary(16) NOT NULL,
  `revision` int NOT NULL,
  `schema_ciphertext` longblob NOT NULL COMMENT '页面 schema 密文，含数据源绑定',
  `schema_checksum` char(64) NOT NULL,
  `created_by` binary(16) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_page_revision` (`template_id`,`revision`),
  KEY `idx_revision_tenant` (`tenant_id`,`template_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED append-only：revision 不得原地修改';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `page_revision`
--

LOCK TABLES `page_revision` WRITE;
/*!40000 ALTER TABLE `page_revision` DISABLE KEYS */;
/*!40000 ALTER TABLE `page_revision` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `page_template`
--

DROP TABLE IF EXISTS `page_template`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `page_template` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `slug` varchar(96) NOT NULL,
  `name` varchar(128) NOT NULL,
  `state` varchar(16) NOT NULL COMMENT 'DRAFT/PUBLISHED/ARCHIVED',
  `head_revision` int NOT NULL DEFAULT '0',
  `published_revision` int DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_page_slug` (`tenant_id`,`slug`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `page_template`
--

LOCK TABLES `page_template` WRITE;
/*!40000 ALTER TABLE `page_template` DISABLE KEYS */;
/*!40000 ALTER TABLE `page_template` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `party_group`
--

DROP TABLE IF EXISTS `party_group`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `party_group` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `activity_id` binary(16) DEFAULT NULL,
  `initiator_id` binary(16) NOT NULL,
  `capacity` int NOT NULL,
  `state` varchar(24) NOT NULL COMMENT 'FORMING/CONFIRMED/DISBANDED/EXPIRED',
  `confirm_deadline_at` datetime(6) NOT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_party_state` (`tenant_id`,`state`,`confirm_deadline_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：组局确认与过期由 worker 判定';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `party_group`
--

LOCK TABLES `party_group` WRITE;
/*!40000 ALTER TABLE `party_group` DISABLE KEYS */;
/*!40000 ALTER TABLE `party_group` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `party_member`
--

DROP TABLE IF EXISTS `party_member`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `party_member` (
  `group_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `account_id` binary(16) NOT NULL,
  `state` varchar(16) NOT NULL COMMENT 'PENDING/JOINED/LEFT/REJECTED',
  `joined_at` datetime(6) NOT NULL,
  PRIMARY KEY (`group_id`,`account_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `party_member`
--

LOCK TABLES `party_member` WRITE;
/*!40000 ALTER TABLE `party_member` DISABLE KEYS */;
/*!40000 ALTER TABLE `party_member` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `payment_callback_inbox`
--

DROP TABLE IF EXISTS `payment_callback_inbox`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `payment_callback_inbox` (
  `id` binary(16) NOT NULL,
  `channel` varchar(24) NOT NULL COMMENT 'WECHAT/TIANQUE/VIRTUAL',
  `notification_id` varchar(128) NOT NULL COMMENT '渠道通知 ID，同 ID 重复投递只处理一次',
  `out_trade_no` varchar(64) DEFAULT NULL,
  `transaction_id` varchar(128) DEFAULT NULL,
  `amount_minor` bigint DEFAULT NULL,
  `currency` char(3) DEFAULT NULL,
  `merchant_id` varchar(64) DEFAULT NULL,
  `raw_ciphertext` longblob NOT NULL COMMENT '原始回调体密文，争议核验唯一依据',
  `signature_verified` tinyint(1) NOT NULL DEFAULT '0',
  `decrypt_state` varchar(16) NOT NULL COMMENT 'OK/BAD_SIGNATURE/BAD_DECRYPT/UNKNOWN_MERCHANT',
  `process_state` varchar(24) NOT NULL COMMENT 'RECEIVED/APPLIED/DUPLICATE/REJECTED/MANUAL',
  `payment_order_id` binary(16) DEFAULT NULL,
  `replay_of` binary(16) DEFAULT NULL,
  `received_at` datetime(6) NOT NULL,
  `processed_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1' COMMENT '行版本号，回调状态推进 CAS 用',
  `trace_id` varchar(64) DEFAULT NULL,
  `tenant_id` bigint DEFAULT NULL COMMENT '回调归属租户（商户号映射），审计归属',
  `payload_digest` varchar(64) DEFAULT NULL COMMENT '规范化报文摘要，三元组判重',
  `raw_state` varchar(48) DEFAULT NULL COMMENT '渠道申报的原始状态',
  `note` varchar(256) DEFAULT NULL COMMENT '判定说明',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_callback_notification` (`channel`,`notification_id`),
  UNIQUE KEY `uk_callback_tx_digest` (`channel`,`transaction_id`,`payload_digest`),
  KEY `idx_callback_state` (`process_state`,`received_at`),
  KEY `idx_callback_order` (`payment_order_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL append-only：回调只能重放，不能人工重复点击业务接口';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `payment_callback_inbox`
--

LOCK TABLES `payment_callback_inbox` WRITE;
/*!40000 ALTER TABLE `payment_callback_inbox` DISABLE KEYS */;
/*!40000 ALTER TABLE `payment_callback_inbox` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `payment_order`
--

DROP TABLE IF EXISTS `payment_order`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `payment_order` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `payer_id` binary(16) NOT NULL,
  `business_type` varchar(32) DEFAULT NULL COMMENT 'V2 资金上下文不承载业务关联，可空',
  `business_id` binary(16) DEFAULT NULL,
  `amount_minor` bigint NOT NULL,
  `currency` char(3) NOT NULL DEFAULT 'CNY',
  `state` varchar(24) NOT NULL COMMENT 'CREATED/AUTHORIZED/PAID/FAILED/CLOSED/REFUNDED_PARTIAL/REFUNDED_FULL',
  `channel` varchar(24) NOT NULL COMMENT 'WECHAT/TIANQUE/VIRTUAL/OFFLINE',
  `channel_txn_id` varchar(128) DEFAULT NULL,
  `merchant_id` varchar(64) DEFAULT NULL,
  `out_trade_no` varchar(64) NOT NULL COMMENT '商户订单号，回调按此定位原订单',
  `idempotency_key` varchar(128) NOT NULL,
  `paid_at` datetime(6) DEFAULT NULL,
  `expires_at` datetime(6) DEFAULT NULL,
  `closed_at` datetime(6) DEFAULT NULL,
  `failure_reason` varchar(256) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `wallet_account_id` binary(16) DEFAULT NULL COMMENT '用户钱包账户（充值到账/余额退款来源）',
  `payee_account_id` binary(16) DEFAULT NULL COMMENT 'capture 分录入账账户（钱包或担保户）',
  `refunded_amount_minor` bigint NOT NULL DEFAULT '0' COMMENT '累计已退金额，退款事实确认后单调递增',
  `trace_id` varchar(64) DEFAULT NULL,
  `checkout_params` text COMMENT '渠道收银台调起参数 JSON（AUTHORIZED 后回读给客户端）；下单前为 NULL',
  `biz_type` varchar(32) DEFAULT NULL COMMENT '业务类型（契约 PaymentBizType 枚举名）',
  `biz_id` binary(16) DEFAULT NULL COMMENT '业务对象 ID（枚举对应的业务实体）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_payment_idempotency` (`idempotency_key`),
  UNIQUE KEY `uk_payment_out_trade_no` (`out_trade_no`),
  KEY `idx_payment_business` (`business_type`,`business_id`),
  KEY `idx_payment_state` (`tenant_id`,`state`,`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='支付意图与渠道状态；履约由 Outbox worker 驱动，不在提交回调里';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `payment_order`
--

LOCK TABLES `payment_order` WRITE;
/*!40000 ALTER TABLE `payment_order` DISABLE KEYS */;
/*!40000 ALTER TABLE `payment_order` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `principal_login_state`
--

DROP TABLE IF EXISTS `principal_login_state`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `principal_login_state` (
  `account_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `failed_attempts` int NOT NULL DEFAULT '0',
  `first_failure_at` datetime(6) DEFAULT NULL,
  `last_failure_at` datetime(6) DEFAULT NULL,
  `locked_until` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`account_id`),
  KEY `idx_login_lock` (`tenant_id`,`locked_until`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：锁定判定依据服务端事实，不按 IP 计数（代理/IP 可轮换）';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `principal_login_state`
--

LOCK TABLES `principal_login_state` WRITE;
/*!40000 ALTER TABLE `principal_login_state` DISABLE KEYS */;
/*!40000 ALTER TABLE `principal_login_state` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `profile_privacy_setting`
--

DROP TABLE IF EXISTS `profile_privacy_setting`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `profile_privacy_setting` (
  `account_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `direct_message_policy` varchar(24) NOT NULL DEFAULT 'EVERYONE' COMMENT 'EVERYONE/VERIFIED_ONLY/FOLLOWERS_ONLY/NONE',
  `show_following_list` tinyint(1) NOT NULL DEFAULT '1' COMMENT '关注列表对谁可见；默认公开',
  `show_favorites_list` tinyint(1) NOT NULL DEFAULT '0' COMMENT '收藏清单对谁可见；默认不公开（收藏本身是隐私）',
  `show_wallet_entry` tinyint(1) NOT NULL DEFAULT '1' COMMENT '个人主页是否展示钱包入口',
  `allow_search_indexing` tinyint(1) NOT NULL DEFAULT '1' COMMENT '本人内容是否允许进搜索镜像',
  `show_campus_badge` tinyint(1) NOT NULL DEFAULT '1' COMMENT '是否展示校园标识（年级/学院徽章）',
  `updated_at` datetime(6) NOT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`account_id`,`tenant_id`),
  KEY `idx_profile_privacy_tenant` (`tenant_id`,`account_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：本人隐私设置当前值，每校一行；变更历史走 operation_audit';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `profile_privacy_setting`
--

LOCK TABLES `profile_privacy_setting` WRITE;
/*!40000 ALTER TABLE `profile_privacy_setting` DISABLE KEYS */;
/*!40000 ALTER TABLE `profile_privacy_setting` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `question_bank_item`
--

DROP TABLE IF EXISTS `question_bank_item`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `question_bank_item` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `course_id` binary(16) DEFAULT NULL,
  `stem_ciphertext` longblob NOT NULL,
  `answer_ciphertext` longblob,
  `kind` varchar(16) NOT NULL,
  `difficulty` int NOT NULL DEFAULT '3',
  `created_by` binary(16) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_question_course` (`course_id`,`kind`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：题库答案密文，防止未授权抓取';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `question_bank_item`
--

LOCK TABLES `question_bank_item` WRITE;
/*!40000 ALTER TABLE `question_bank_item` DISABLE KEYS */;
/*!40000 ALTER TABLE `question_bank_item` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `rate_limit_bucket`
--

DROP TABLE IF EXISTS `rate_limit_bucket`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `rate_limit_bucket` (
  `id` binary(16) NOT NULL,
  `scope` varchar(64) NOT NULL COMMENT 'login/sms/publish/search/pay/refund/withdraw/admin',
  `principal_hash` char(64) NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `capacity` int NOT NULL,
  `refill_per_second` decimal(10,4) NOT NULL,
  `tokens` decimal(10,4) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bucket` (`scope`,`principal_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='持久桶兜底，Redis 可用时走 Redis';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `rate_limit_bucket`
--

LOCK TABLES `rate_limit_bucket` WRITE;
/*!40000 ALTER TABLE `rate_limit_bucket` DISABLE KEYS */;
INSERT INTO `rate_limit_bucket` VALUES (_binary 'H\�\�\�\nWO6�^\�y{>','login','868e3410d21e5a4026d718d0516d63787b3a4f9712f1906c2d0e4f8929564125',NULL,5,0.0833,0.1575,'2026-09-21 00:38:11.555485');
/*!40000 ALTER TABLE `rate_limit_bucket` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `reconciliation_run`
--

DROP TABLE IF EXISTS `reconciliation_run`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `reconciliation_run` (
  `id` binary(16) NOT NULL,
  `run_date` date NOT NULL,
  `scope` varchar(64) NOT NULL,
  `checked_count` bigint NOT NULL DEFAULT '0',
  `diff_count` bigint NOT NULL DEFAULT '0',
  `ledger_sum_minor` bigint DEFAULT NULL,
  `channel_sum_minor` bigint DEFAULT NULL,
  `state` varchar(16) NOT NULL COMMENT 'RUNNING/SUCCEEDED/FAILED_WITH_DIFF',
  `started_at` datetime(6) NOT NULL,
  `finished_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_recon_run` (`run_date`,`scope`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL append-only：对账结果留痕';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `reconciliation_run`
--

LOCK TABLES `reconciliation_run` WRITE;
/*!40000 ALTER TABLE `reconciliation_run` DISABLE KEYS */;
/*!40000 ALTER TABLE `reconciliation_run` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `refund_order`
--

DROP TABLE IF EXISTS `refund_order`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `refund_order` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `payment_order_id` binary(16) NOT NULL,
  `amount_minor` bigint NOT NULL,
  `currency` char(3) NOT NULL DEFAULT 'CNY',
  `state` varchar(24) NOT NULL COMMENT 'REQUESTED/PROCESSING/SUCCEEDED/FAILED',
  `reason` varchar(512) NOT NULL,
  `business_event_id` varchar(160) NOT NULL,
  `requested_by` binary(16) DEFAULT NULL COMMENT 'V2 域聚合无申请人字段，可空',
  `approval_ref` varchar(128) DEFAULT NULL COMMENT '管理员强制退款必须留审批引用',
  `channel_refund_id` varchar(128) DEFAULT NULL,
  `succeeded_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL,
  `funding_account_id` binary(16) DEFAULT NULL COMMENT '资金当前所在账户（钱包或担保户）',
  `channel` varchar(24) DEFAULT NULL COMMENT '退款渠道，聚合必填',
  `merchant_id` varchar(64) DEFAULT NULL,
  `attempts` int NOT NULL DEFAULT '0' COMMENT '渠道提交尝试次数',
  `compensation_case_id` binary(16) DEFAULT NULL COMMENT '重试耗尽后接管的补偿工单',
  `trace_id` varchar(64) DEFAULT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_refund_business_event` (`business_event_id`),
  KEY `idx_refund_payment` (`payment_order_id`,`state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='累计退款不得超过实付，终态不可再迁';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `refund_order`
--

LOCK TABLES `refund_order` WRITE;
/*!40000 ALTER TABLE `refund_order` DISABLE KEYS */;
/*!40000 ALTER TABLE `refund_order` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `schema_catalog`
--

DROP TABLE IF EXISTS `schema_catalog`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `schema_catalog` (
  `table_name` varchar(64) NOT NULL,
  `classification` varchar(32) NOT NULL COMMENT 'TENANT_OWNED/USER_OWNED/GLOBAL/CROSS_TENANT_READ_MODEL',
  `tenant_column` varchar(64) DEFAULT NULL COMMENT '实际承载租户收窄的列名，TENANT_OWNED 必填',
  `owner_column` varchar(64) DEFAULT NULL COMMENT 'USER_OWNED 的归属列',
  `append_only` tinyint(1) NOT NULL DEFAULT '0',
  `pii_columns` varchar(512) DEFAULT NULL COMMENT '逗号分隔；含 PII 的列必须登记，脱敏门禁据此检查日志与响应',
  `retention_days` int DEFAULT NULL COMMENT 'NULL 表示永久；审计与账务事实必须永久或按合规期限',
  `tenant_nullable_reason` varchar(512) DEFAULT NULL COMMENT 'GLOBAL/USER_OWNED 出现可空 tenant_id 时必须说明用途',
  `owner_team` varchar(32) NOT NULL,
  `created_by_migration` varchar(64) NOT NULL,
  PRIMARY KEY (`table_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL：schema 元数据自身不参与租户收窄';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `schema_catalog`
--

LOCK TABLES `schema_catalog` WRITE;
/*!40000 ALTER TABLE `schema_catalog` DISABLE KEYS */;
INSERT INTO `schema_catalog` VALUES ('access_policy_change','TENANT_OWNED','tenant_id',NULL,1,NULL,2555,NULL,'identity','V1__v2_baseline.sql'),('account','USER_OWNED',NULL,'id',0,'phone_ciphertext,phone_hmac_index,mfa_secret_ref',NULL,'home_school_id 只表达归属，不参与查询收窄','identity','V1__v2_baseline.sql'),('activity','TENANT_OWNED','tenant_id',NULL,0,'body_ciphertext',NULL,NULL,'platform','V7__community_operation_course_ai.sql'),('activity_signup','TENANT_OWNED','tenant_id',NULL,0,NULL,2555,NULL,'platform','V7__community_operation_course_ai.sql'),('ad_slot','TENANT_OWNED','tenant_id',NULL,0,'creative_ciphertext',NULL,NULL,'platform','V7__community_operation_course_ai.sql'),('admin_export_job','GLOBAL',NULL,NULL,0,'filter_ciphertext,masked_columns',400,'平台级导出允许跨校，必须走审计与脱敏登记','platform','V6__search_and_read_models.sql'),('ai_conversation','TENANT_OWNED','tenant_id',NULL,0,NULL,400,NULL,'platform','V7__community_operation_course_ai.sql'),('ai_message','TENANT_OWNED','tenant_id',NULL,0,'content_ciphertext',400,NULL,'platform','V7__community_operation_course_ai.sql'),('ai_rag_citation','TENANT_OWNED','tenant_id',NULL,0,'excerpt_ciphertext',730,NULL,'platform','V7__community_operation_course_ai.sql'),('ai_usage_record','TENANT_OWNED','tenant_id',NULL,0,'failure_reason',730,NULL,'platform','V7__community_operation_course_ai.sql'),('announcement','TENANT_OWNED','tenant_id',NULL,0,'body_ciphertext',NULL,NULL,'platform','V7__community_operation_course_ai.sql'),('arbitration_case','TENANT_OWNED','tenant_id',NULL,0,'evidence_json_ciphertext',2555,NULL,'commerce','V1__v2_baseline.sql'),('board','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'platform','V7__community_operation_course_ai.sql'),('board_moderator','TENANT_OWNED','tenant_id',NULL,0,NULL,2555,NULL,'platform','V7__community_operation_course_ai.sql'),('channel_statement_row','GLOBAL',NULL,NULL,0,'out_trade_no,channel_txn_id',2555,NULL,'money','V2__v2_money_and_audit.sql'),('clock_in_record','TENANT_OWNED','tenant_id',NULL,0,NULL,730,NULL,'platform','V7__community_operation_course_ai.sql'),('commerce_command_claim','TENANT_OWNED','tenant_id',NULL,0,NULL,400,NULL,'commerce','V14__commerce_state_machine_persistence.sql'),('commerce_order_counter','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'commerce','V14__commerce_state_machine_persistence.sql'),('commerce_settlement_command','TENANT_OWNED','tenant_id',NULL,0,NULL,2555,NULL,'commerce','V14__commerce_state_machine_persistence.sql'),('compensation_case','GLOBAL',NULL,NULL,0,'detail_ciphertext',2555,'补偿工单可为平台级账户差异','money','V2__v2_money_and_audit.sql'),('content','TENANT_OWNED','tenant_id',NULL,0,'body_ciphertext,repost_note_ciphertext,lost_found_ciphertext',NULL,NULL,'content','V1__v2_baseline.sql'),('content_comment','TENANT_OWNED','tenant_id',NULL,0,'body_ciphertext,mention_ciphertext',NULL,NULL,'social','V1__v2_baseline.sql'),('content_fact','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'content','V12__content_facts_shares_mirror.sql'),('content_media','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'content','V1__v2_baseline.sql'),('content_notification_mirror','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'content','V12__content_facts_shares_mirror.sql'),('content_reaction','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'social','V1__v2_baseline.sql'),('content_report','TENANT_OWNED','tenant_id',NULL,0,'detail',2555,NULL,'platform','V1__v2_baseline.sql'),('content_topic','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'content','V7__community_operation_course_ai.sql'),('conversation','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'social','V1__v2_baseline.sql'),('course','TENANT_OWNED','tenant_id',NULL,0,'external_ref_ciphertext',NULL,NULL,'platform','V7__community_operation_course_ai.sql'),('course_material','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'platform','V7__community_operation_course_ai.sql'),('course_rating','TENANT_OWNED','tenant_id',NULL,0,'comment_ciphertext',NULL,NULL,'platform','V7__community_operation_course_ai.sql'),('course_session','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'platform','V7__community_operation_course_ai.sql'),('credential','USER_OWNED',NULL,'account_id',0,'digest,identifier_ciphertext,identifier_hmac',NULL,NULL,'identity','V1__v2_baseline.sql'),('cross_tenant_analytics_view','CROSS_TENANT_READ_MODEL','tenant_id',NULL,0,NULL,730,NULL,'platform','V6__search_and_read_models.sql'),('dead_letter_event','GLOBAL',NULL,NULL,0,'payload_ciphertext',400,NULL,'platform','V5__outbox_inbox_jobs.sql'),('device_session','TENANT_OWNED','tenant_id',NULL,0,NULL,400,NULL,'identity','V1__v2_baseline.sql'),('direct_message','TENANT_OWNED','tenant_id',NULL,0,'body_ciphertext',365,NULL,'social','V1__v2_baseline.sql'),('durable_job','GLOBAL',NULL,NULL,0,'payload_ciphertext',400,'任务按 job_type+business_key 全局唯一','platform','V5__outbox_inbox_jobs.sql'),('entitlement_grant','TENANT_OWNED','tenant_id',NULL,0,NULL,730,NULL,'money','V2__v2_money_and_audit.sql'),('errand_order','TENANT_OWNED','tenant_id',NULL,0,'pickup_code',2555,NULL,'commerce','V1__v2_baseline.sql'),('errand_rider_document','TENANT_OWNED','tenant_id',NULL,0,NULL,2555,NULL,'commerce','V18__commerce_listing_and_rider_self_service.sql'),('errand_rider_profile','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'commerce','V1__v2_baseline.sql'),('errand_settlement_fact','TENANT_OWNED','tenant_id',NULL,1,NULL,2555,NULL,'commerce','V1__v2_baseline.sql'),('event_replay_request','GLOBAL',NULL,NULL,0,'scope_criterion',2555,'重放授权记录属于审计事实','platform','V5__outbox_inbox_jobs.sql'),('favorite_folder','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'social','V1__v2_baseline.sql'),('favorite_item','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'social','V1__v2_baseline.sql'),('feed_rank_bucket','TENANT_OWNED','tenant_id',NULL,0,NULL,30,NULL,'content','V6__search_and_read_models.sql'),('feedback_ticket','TENANT_OWNED','tenant_id',NULL,0,'detail_ciphertext,contact_ciphertext',730,NULL,'platform','V7__community_operation_course_ai.sql'),('follow_fact','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'social','V1__v2_baseline.sql'),('historical_id_map','GLOBAL',NULL,NULL,1,'source_id',2555,'历史 ID 只用于审计追溯','dba','V4__historical_id_map.sql'),('idempotency_record','GLOBAL',NULL,NULL,0,'response_snapshot_ciphertext',400,NULL,'platform','V2__v2_money_and_audit.sql'),('import_batch','GLOBAL',NULL,NULL,0,'notes',2555,'导入簿记跨全租户，无收窄语义','dba','V4__historical_id_map.sql'),('import_table_checkpoint','GLOBAL',NULL,NULL,0,NULL,400,NULL,'dba','V4__historical_id_map.sql'),('import_variance','GLOBAL',NULL,NULL,1,'reason',2555,'差异结论必须永久留痕','dba','V4__historical_id_map.sql'),('inbox_event','GLOBAL',NULL,NULL,0,'result_summary',2555,'消费事实必须永久可追溯，不按租户收窄','platform','V5__outbox_inbox_jobs.sql'),('job_run_history','GLOBAL',NULL,NULL,1,NULL,400,NULL,'platform','V5__outbox_inbox_jobs.sql'),('ledger_account','GLOBAL',NULL,'owner_id',0,NULL,NULL,'平台担保池/收入户无学校归属，tenant_id 只做审计归属','money','V2__v2_money_and_audit.sql'),('logistics_event','TENANT_OWNED','tenant_id',NULL,1,'tracking_no_ciphertext',730,NULL,'commerce','V1__v2_baseline.sql'),('lottery_draw','TENANT_OWNED','tenant_id',NULL,1,'winner_json_ciphertext',2555,NULL,'platform','V7__community_operation_course_ai.sql'),('media_object','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'platform','V1__v2_baseline.sql'),('mfa_enrollment_ticket','TENANT_OWNED','tenant_id','account_id',0,'secret_ref,secret_ciphertext,provisioning_uri_digest',30,NULL,'identity','V8__identity_runtime_facts.sql'),('moderation_queue_item','TENANT_OWNED','tenant_id',NULL,0,'reason',730,NULL,'platform','V7__community_operation_course_ai.sql'),('money_ledger_entry','GLOBAL',NULL,NULL,1,NULL,NULL,'分录跟随账户，平台级分录无租户；tenant_id 只做审计归属','money','V2__v2_money_and_audit.sql'),('notification','TENANT_OWNED','tenant_id',NULL,0,'title_ciphertext,body_ciphertext',180,NULL,'platform','V1__v2_baseline.sql'),('notification_preference','USER_OWNED',NULL,'account_id',0,'push_token_ciphertext',NULL,'tenant_id 仅表达注册归属审计，查询一律按 account_id 收窄','platform','V17__platform_adapter_fact_columns.sql'),('operation_audit','GLOBAL',NULL,NULL,1,'before_summary_ciphertext,after_summary_ciphertext',2555,'平台级操作无租户；tenant_id 只做审计归属','platform','V2__v2_money_and_audit.sql'),('outbox_event','GLOBAL',NULL,NULL,0,'payload_ciphertext',400,'事件按 aggregate/租户/时间范围重放，tenant_id 只做路由与筛选','platform','V5__outbox_inbox_jobs.sql'),('page_release','TENANT_OWNED','tenant_id',NULL,0,'failure_reason',2555,NULL,'platform','V7__community_operation_course_ai.sql'),('page_revision','TENANT_OWNED','tenant_id',NULL,1,'schema_ciphertext',2555,NULL,'platform','V7__community_operation_course_ai.sql'),('page_template','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'platform','V7__community_operation_course_ai.sql'),('party_group','TENANT_OWNED','tenant_id',NULL,0,NULL,730,NULL,'platform','V7__community_operation_course_ai.sql'),('party_member','TENANT_OWNED','tenant_id',NULL,0,NULL,730,NULL,'platform','V7__community_operation_course_ai.sql'),('payment_callback_inbox','GLOBAL',NULL,NULL,1,'raw_ciphertext,out_trade_no,transaction_id',2555,'回调是渠道原始事实，必须跨校可查','money','V5__outbox_inbox_jobs.sql'),('payment_order','TENANT_OWNED','tenant_id',NULL,0,NULL,2555,NULL,'money','V2__v2_money_and_audit.sql'),('principal_login_state','TENANT_OWNED','tenant_id','account_id',0,NULL,90,NULL,'identity','V8__identity_runtime_facts.sql'),('profile_privacy_setting','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'social','V19__profile_privacy_settings.sql'),('question_bank_item','TENANT_OWNED','tenant_id',NULL,0,'stem_ciphertext,answer_ciphertext',NULL,NULL,'platform','V7__community_operation_course_ai.sql'),('rate_limit_bucket','GLOBAL',NULL,NULL,0,NULL,90,'限流按 principal 计数，tenant 仅用于分档','platform','V2__v2_money_and_audit.sql'),('reconciliation_run','GLOBAL',NULL,NULL,1,NULL,2555,NULL,'money','V2__v2_money_and_audit.sql'),('refund_order','TENANT_OWNED','tenant_id',NULL,0,'reason',2555,NULL,'money','V2__v2_money_and_audit.sql'),('school','GLOBAL',NULL,NULL,0,'domain_suffix_ciphertext',NULL,NULL,'identity','V1__v2_baseline.sql'),('school_access_policy','GLOBAL',NULL,NULL,0,NULL,NULL,'策略以学校为主体，学校即租户本身','identity','V9__identity_persistence_columns.sql'),('score_entry','TENANT_OWNED','tenant_id',NULL,1,NULL,2555,NULL,'money','V7__community_operation_course_ai.sql'),('search_document_content','TENANT_OWNED','tenant_id',NULL,0,'searchable_text,excerpt_if_denied',400,NULL,'platform','V6__search_and_read_models.sql'),('search_hot_word','TENANT_OWNED','tenant_id',NULL,0,'word',90,NULL,'platform','V6__search_and_read_models.sql'),('search_index_build_run','GLOBAL',NULL,NULL,0,NULL,400,'索引构建是平台级运维记录','platform','V6__search_and_read_models.sql'),('secondhand_listing','TENANT_OWNED','tenant_id',NULL,0,'description_ciphertext',NULL,NULL,'commerce','V1__v2_baseline.sql'),('secondhand_listing_reservation','TENANT_OWNED','tenant_id',NULL,0,NULL,400,NULL,'commerce','V14__commerce_state_machine_persistence.sql'),('secondhand_listing_stock','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'commerce','V14__commerce_state_machine_persistence.sql'),('secondhand_order','TENANT_OWNED','tenant_id',NULL,0,NULL,2555,NULL,'commerce','V1__v2_baseline.sql'),('secondhand_order_arbitration','TENANT_OWNED','tenant_id',NULL,0,'arbitrations_ciphertext',2555,NULL,'commerce','V14__commerce_state_machine_persistence.sql'),('secondhand_settlement_fact','TENANT_OWNED','tenant_id',NULL,1,NULL,2555,NULL,'commerce','V1__v2_baseline.sql'),('security_event','GLOBAL',NULL,NULL,1,'detail_ciphertext',730,'跨租户安全事件（如伪造 schoolId）必须能落库','platform','V2__v2_money_and_audit.sql'),('session_family_revocation','TENANT_OWNED','tenant_id',NULL,1,NULL,400,NULL,'identity','V8__identity_runtime_facts.sql'),('settlement_record','GLOBAL',NULL,NULL,0,NULL,2555,'结算记录跨账户/跨校，tenant_id 只做审计归属','money','V2__v2_money_and_audit.sql'),('share_grant','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'content','V12__content_facts_shares_mirror.sql'),('sms_verification_code','TENANT_OWNED','tenant_id',NULL,0,'phone_hmac_index,code_digest',30,NULL,'identity','V8__identity_runtime_facts.sql'),('stats_counter','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'platform','V6__search_and_read_models.sql'),('student_verification','TENANT_OWNED','tenant_id',NULL,0,'student_number_digest,student_number_hmac',2555,NULL,'identity','V1__v2_baseline.sql'),('teacher','TENANT_OWNED','tenant_id',NULL,0,'external_ref_ciphertext',NULL,NULL,'platform','V7__community_operation_course_ai.sql'),('tenant_membership','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'identity','V1__v2_baseline.sql'),('token_revocation','GLOBAL',NULL,NULL,0,NULL,60,'撤销查询只按 jti，不能被租户收窄','identity','V8__identity_runtime_facts.sql'),('topic','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'content','V7__community_operation_course_ai.sql'),('trade_order_move','TENANT_OWNED','tenant_id',NULL,1,NULL,2555,NULL,'commerce','V14__commerce_state_machine_persistence.sql'),('user_profile_privacy','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'identity','V1__v2_baseline.sql'),('vip_subscription','TENANT_OWNED','tenant_id',NULL,0,NULL,NULL,NULL,'money','V2__v2_money_and_audit.sql'),('wallet_account','TENANT_OWNED','tenant_id','account_id',0,NULL,NULL,NULL,'money','V2__v2_money_and_audit.sql'),('wallet_projection_receipt','GLOBAL',NULL,'account_id',1,NULL,2555,'回执跟随钱包账户，tenant_id 只做审计归属','money','V15__money_adapter_columns.sql');
/*!40000 ALTER TABLE `schema_catalog` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `school`
--

DROP TABLE IF EXISTS `school`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `school` (
  `id` bigint NOT NULL COMMENT '数字租户 ID：跨环境稳定，是 tenant_id 的取值域',
  `aggregate_id` binary(16) NOT NULL COMMENT '事件流用的 PublicId；主键 id 是数字租户 ID，不进契约',
  `code` varchar(64) NOT NULL COMMENT '学校稳定编码，跨环境一致，供 ETL 对齐',
  `name` varchar(128) NOT NULL,
  `status` varchar(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/DISABLED',
  `student_verification_enabled` tinyint(1) NOT NULL DEFAULT '0',
  `access_policy_mode` varchar(32) NOT NULL DEFAULT 'OFF' COMMENT 'OFF/VERIFIED_ONLY/VERIFIED_SAME_SCHOOL',
  `domain_suffix_ciphertext` varbinary(512) DEFAULT NULL COMMENT 'AES-256-GCM 加密的邮箱域名后缀，AAD 绑 school_id',
  `policy_version` bigint NOT NULL DEFAULT '1' COMMENT '每次策略变更 +1，缓存 key 与 ES filter 必带',
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `deleted_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1' COMMENT '行版本号，CAS 用；与 policy_version（策略变更次数）无关',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_school_code` (`code`),
  UNIQUE KEY `uk_school_aggregate` (`aggregate_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL 表：学校是租户本身，不按 tenant_id 收窄';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `school`
--

LOCK TABLES `school` WRITE;
/*!40000 ALTER TABLE `school` DISABLE KEYS */;
/*!40000 ALTER TABLE `school` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `school_access_policy`
--

DROP TABLE IF EXISTS `school_access_policy`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `school_access_policy` (
  `school_id` bigint NOT NULL,
  `mode` varchar(32) NOT NULL COMMENT 'OFF/VERIFIED_ONLY/VERIFIED_SAME_SCHOOL',
  `student_verification_enabled` tinyint(1) NOT NULL DEFAULT '0',
  `policy_version` bigint NOT NULL DEFAULT '1' COMMENT '每次变更 +1；缓存 key 与 ES filter 必带',
  `updated_at` datetime(6) NOT NULL,
  `updated_by` binary(16) DEFAULT NULL COMMENT '系统初始化时为 NULL，人工变更必填',
  `change_reason` varchar(512) DEFAULT NULL,
  PRIMARY KEY (`school_id`),
  KEY `idx_access_policy_version` (`policy_version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL：学校是租户本身；策略变更影响全域可见性判定';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `school_access_policy`
--

LOCK TABLES `school_access_policy` WRITE;
/*!40000 ALTER TABLE `school_access_policy` DISABLE KEYS */;
/*!40000 ALTER TABLE `school_access_policy` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `score_entry`
--

DROP TABLE IF EXISTS `score_entry`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `score_entry` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `account_id` binary(16) NOT NULL,
  `change_amount` int NOT NULL,
  `balance_after` int NOT NULL,
  `reason_code` varchar(48) NOT NULL,
  `business_event_id` varchar(160) NOT NULL,
  `reversal_of` binary(16) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_score_event` (`business_event_id`),
  KEY `idx_score_account` (`account_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED append-only：积分也是事实，冲销用反向记录';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `score_entry`
--

LOCK TABLES `score_entry` WRITE;
/*!40000 ALTER TABLE `score_entry` DISABLE KEYS */;
/*!40000 ALTER TABLE `score_entry` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `search_document_content`
--

DROP TABLE IF EXISTS `search_document_content`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `search_document_content` (
  `content_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `author_id` binary(16) NOT NULL,
  `author_verification` varchar(16) NOT NULL,
  `author_school_id` bigint DEFAULT NULL,
  `policy_version` bigint NOT NULL COMMENT 'ES query filter 必带，策略变更后必须重索引',
  `anonymous` tinyint(1) NOT NULL DEFAULT '0',
  `searchable_text` varchar(2048) NOT NULL COMMENT '仅标题 + 允许检索的脱敏摘要',
  `excerpt_if_denied` varchar(128) NOT NULL COMMENT '被策略拒绝时展示的占位文案',
  `board_id` binary(16) DEFAULT NULL,
  `topic_ids` varchar(512) DEFAULT NULL,
  `state` varchar(24) NOT NULL,
  `engagement_score` bigint NOT NULL DEFAULT '0',
  `published_at` datetime(6) DEFAULT NULL,
  `indexed_at` datetime(6) NOT NULL,
  PRIMARY KEY (`content_id`),
  KEY `idx_search_tenant` (`tenant_id`,`state`,`published_at`),
  KEY `idx_search_policy` (`policy_version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：MySQL 侧索引镜像，ES 可从此全量重建';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `search_document_content`
--

LOCK TABLES `search_document_content` WRITE;
/*!40000 ALTER TABLE `search_document_content` DISABLE KEYS */;
/*!40000 ALTER TABLE `search_document_content` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `search_hot_word`
--

DROP TABLE IF EXISTS `search_hot_word`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `search_hot_word` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `word` varchar(64) NOT NULL,
  `bucket_date` date NOT NULL,
  `hits` bigint NOT NULL DEFAULT '0',
  `blocked` tinyint(1) NOT NULL DEFAULT '0' COMMENT '运营屏蔽位',
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_hot_word` (`tenant_id`,`word`,`bucket_date`),
  KEY `idx_hot_word_rank` (`tenant_id`,`bucket_date`,`hits`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：私密内容不得进入热词统计';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `search_hot_word`
--

LOCK TABLES `search_hot_word` WRITE;
/*!40000 ALTER TABLE `search_hot_word` DISABLE KEYS */;
/*!40000 ALTER TABLE `search_hot_word` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `search_index_build_run`
--

DROP TABLE IF EXISTS `search_index_build_run`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `search_index_build_run` (
  `id` binary(16) NOT NULL,
  `index_name` varchar(64) NOT NULL,
  `alias_name` varchar(64) NOT NULL,
  `mapping_version` int NOT NULL,
  `phase` varchar(24) NOT NULL COMMENT 'REBUILD/CATCH_UP/VERIFY/SWAP',
  `state` varchar(16) NOT NULL COMMENT 'RUNNING/SUCCEEDED/FAILED',
  `cursor_content_id` binary(16) DEFAULT NULL,
  `docs_expected` bigint DEFAULT NULL,
  `docs_indexed` bigint NOT NULL DEFAULT '0',
  `docs_mismatched` bigint NOT NULL DEFAULT '0',
  `started_at` datetime(6) NOT NULL,
  `finished_at` datetime(6) DEFAULT NULL,
  `operator_id` binary(16) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1' COMMENT '行版本号，游标推进/结单 CAS 用',
  PRIMARY KEY (`id`),
  KEY `idx_build_run` (`index_name`,`started_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL：索引模板/别名/重建/校验/追平的执行记录';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `search_index_build_run`
--

LOCK TABLES `search_index_build_run` WRITE;
/*!40000 ALTER TABLE `search_index_build_run` DISABLE KEYS */;
/*!40000 ALTER TABLE `search_index_build_run` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `secondhand_listing`
--

DROP TABLE IF EXISTS `secondhand_listing`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `secondhand_listing` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `seller_id` binary(16) NOT NULL,
  `title` varchar(200) NOT NULL,
  `description_ciphertext` longblob,
  `condition_level` varchar(16) NOT NULL DEFAULT 'GOOD' COMMENT '成色：NEW/LIKE_NEW/GOOD/FAIR/BROKEN',
  `category` varchar(32) DEFAULT NULL COMMENT '类目标识（展示口径，服务端无类目字典约束）',
  `media_ids` varchar(512) DEFAULT NULL COMMENT '图片媒体 ID CSV（UUIDv7，最多 9 张，顺序即展示序）',
  `contact_policy` varchar(16) NOT NULL DEFAULT 'DM_ONLY' COMMENT '联系方式披露口径：DM_ONLY/DM_OR_VERIFY',
  `view_count` bigint NOT NULL DEFAULT '0' COMMENT '详情浏览计数，由读路径批量推进，绝不按单次点击写库',
  `price_minor` bigint NOT NULL,
  `currency` char(3) NOT NULL DEFAULT 'CNY',
  `free_gift` tinyint(1) NOT NULL DEFAULT '0',
  `state` varchar(24) NOT NULL COMMENT 'DRAFT/ON_SALE/LOCKED/SOLD/REMOVED（SecondhandListing.State 枚举名）',
  `tags` varchar(512) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `deleted_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_listing_tenant` (`tenant_id`,`state`,`id`),
  KEY `idx_listing_seller` (`seller_id`,`state`),
  KEY `idx_listing_seller_page` (`seller_id`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `secondhand_listing`
--

LOCK TABLES `secondhand_listing` WRITE;
/*!40000 ALTER TABLE `secondhand_listing` DISABLE KEYS */;
/*!40000 ALTER TABLE `secondhand_listing` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `secondhand_listing_reservation`
--

DROP TABLE IF EXISTS `secondhand_listing_reservation`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `secondhand_listing_reservation` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `listing_id` binary(16) NOT NULL,
  `order_id` binary(16) NOT NULL,
  `quantity` int NOT NULL,
  `idempotency_key` varchar(320) NOT NULL,
  `state` varchar(16) NOT NULL COMMENT 'ACTIVE/CONSUMED/RELEASED',
  `expires_at` datetime(6) NOT NULL COMMENT '预约 TTL，超时由超时任务调 release 归还',
  `released_at` datetime(6) DEFAULT NULL,
  `release_reason` varchar(128) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_reservation_order` (`listing_id`,`order_id`),
  KEY `idx_reservation_expiry` (`state`,`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：下单到付款之间的显式预占，防超卖的唯一事实';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `secondhand_listing_reservation`
--

LOCK TABLES `secondhand_listing_reservation` WRITE;
/*!40000 ALTER TABLE `secondhand_listing_reservation` DISABLE KEYS */;
/*!40000 ALTER TABLE `secondhand_listing_reservation` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `secondhand_listing_stock`
--

DROP TABLE IF EXISTS `secondhand_listing_stock`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `secondhand_listing_stock` (
  `listing_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `available` int NOT NULL COMMENT '可预约余量；由发布/上下架流程写初值，预约只做条件增减',
  `version` bigint NOT NULL DEFAULT '1',
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`listing_id`),
  KEY `idx_sh_stock_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：库存事实在 MySQL，Redis 只做热点加速';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `secondhand_listing_stock`
--

LOCK TABLES `secondhand_listing_stock` WRITE;
/*!40000 ALTER TABLE `secondhand_listing_stock` DISABLE KEYS */;
/*!40000 ALTER TABLE `secondhand_listing_stock` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `secondhand_order`
--

DROP TABLE IF EXISTS `secondhand_order`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `secondhand_order` (
  `id` binary(16) NOT NULL,
  `order_no` varchar(64) NOT NULL COMMENT '对外可读订单号，契约里不出现自增/二进制主键',
  `item_title` varchar(200) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `listing_id` binary(16) NOT NULL,
  `buyer_id` binary(16) NOT NULL,
  `seller_id` binary(16) NOT NULL,
  `amount_minor` bigint NOT NULL,
  `paid_minor` bigint NOT NULL DEFAULT '0' COMMENT '实付金额；聚合不变量保证不得超过 amount_minor',
  `currency` char(3) NOT NULL DEFAULT 'CNY',
  `payer_account_id` binary(16) DEFAULT NULL COMMENT '买家付款账户（ledger_account.id）',
  `holding_account_id` binary(16) DEFAULT NULL COMMENT '平台担保持有账户',
  `order_state` varchar(24) NOT NULL COMMENT 'CREATED/RESERVED/PAID/SHIPPED/COMPLETED/CANCELLED/CLOSED',
  `payment_state` varchar(32) NOT NULL COMMENT 'UNPAID/AUTHORIZED/PAID/REFUND_REQUESTED/REFUNDED_PARTIAL/REFUNDED_FULL',
  `shipping_state` varchar(24) NOT NULL COMMENT 'NOT_SHIPPED/SHIPPED/RECEIVED/RETURNED',
  `escrow_state` varchar(24) NOT NULL COMMENT 'NONE/HELD/RELEASE_READY/RELEASED/REFUNDED',
  `settlement_state` varchar(32) NOT NULL COMMENT 'NOT_SETTLED/SETTLEMENT_REQUESTED/SETTLED/SETTLEMENT_FAILED',
  `refunded_minor` bigint NOT NULL DEFAULT '0',
  `shipped_at` datetime(6) DEFAULT NULL,
  `received_at` datetime(6) DEFAULT NULL,
  `paid_at` datetime(6) DEFAULT NULL,
  `completed_at` datetime(6) DEFAULT NULL,
  `cancelled_at` datetime(6) DEFAULT NULL,
  `closed_at` datetime(6) DEFAULT NULL,
  `auto_receive_at` datetime(6) DEFAULT NULL COMMENT '超时自动确认时间点，由 worker 判定',
  `version` bigint NOT NULL DEFAULT '1',
  `created_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sh_order_no` (`tenant_id`,`order_no`),
  KEY `idx_sh_order_tenant` (`tenant_id`,`order_state`,`id`),
  KEY `idx_sh_order_buyer` (`buyer_id`,`id`),
  KEY `idx_sh_order_seller` (`seller_id`,`id`),
  KEY `idx_sh_order_auto` (`auto_receive_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：订单/支付/发货/担保/结算五个事实分离，禁止单枚举覆盖';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `secondhand_order`
--

LOCK TABLES `secondhand_order` WRITE;
/*!40000 ALTER TABLE `secondhand_order` DISABLE KEYS */;
/*!40000 ALTER TABLE `secondhand_order` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `secondhand_order_arbitration`
--

DROP TABLE IF EXISTS `secondhand_order_arbitration`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `secondhand_order_arbitration` (
  `order_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `arbitrations_ciphertext` longblob NOT NULL COMMENT 'ArbitrationCase 值列表 JSON 密文，AAD 绑定订单号',
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`order_id`),
  KEY `idx_sh_arbitration_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：仲裁案是二手订单聚合内的值列表，随 CAS 同事务整列重写';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `secondhand_order_arbitration`
--

LOCK TABLES `secondhand_order_arbitration` WRITE;
/*!40000 ALTER TABLE `secondhand_order_arbitration` DISABLE KEYS */;
/*!40000 ALTER TABLE `secondhand_order_arbitration` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `secondhand_settlement_fact`
--

DROP TABLE IF EXISTS `secondhand_settlement_fact`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `secondhand_settlement_fact` (
  `order_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `settlement_type` varchar(32) NOT NULL COMMENT 'ESCROW_RELEASE/ESCROW_REFUND',
  `business_event_id` varchar(160) NOT NULL COMMENT '唯一键：同一订单同一类型只成功一次',
  `amount_minor` bigint NOT NULL,
  `currency` char(3) NOT NULL,
  `requested_at` datetime(6) NOT NULL,
  `completed_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`order_id`,`settlement_type`),
  UNIQUE KEY `uk_sh_settlement_event` (`business_event_id`),
  KEY `idx_sh_settlement_tenant` (`tenant_id`,`requested_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED append-only：放款/退款事实不得覆盖';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `secondhand_settlement_fact`
--

LOCK TABLES `secondhand_settlement_fact` WRITE;
/*!40000 ALTER TABLE `secondhand_settlement_fact` DISABLE KEYS */;
/*!40000 ALTER TABLE `secondhand_settlement_fact` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `security_event`
--

DROP TABLE IF EXISTS `security_event`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `security_event` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `kind` varchar(48) NOT NULL COMMENT 'LOGIN_FAILED/TOKEN_REPLAY/MFA_MISSING/TENANT_FORGERY/CALLBACK_BAD_SIGNATURE/RATE_LIMIT_HIT',
  `account_id` binary(16) DEFAULT NULL,
  `detail_ciphertext` longblob,
  `trace_id` varchar(64) DEFAULT NULL,
  `occurred_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_security_event` (`kind`,`occurred_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='append-only';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `security_event`
--

LOCK TABLES `security_event` WRITE;
/*!40000 ALTER TABLE `security_event` DISABLE KEYS */;
/*!40000 ALTER TABLE `security_event` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `session_family_revocation`
--

DROP TABLE IF EXISTS `session_family_revocation`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `session_family_revocation` (
  `family_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `account_id` binary(16) NOT NULL,
  `reason` varchar(48) NOT NULL COMMENT 'REFRESH_REPLAY/ADMIN_KILL_ALL/ACCOUNT_DELETED',
  `revoked_at` datetime(6) NOT NULL,
  PRIMARY KEY (`family_id`),
  KEY `idx_family_account` (`account_id`,`revoked_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：Refresh Token 重放后整族撤销的事实依据';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `session_family_revocation`
--

LOCK TABLES `session_family_revocation` WRITE;
/*!40000 ALTER TABLE `session_family_revocation` DISABLE KEYS */;
/*!40000 ALTER TABLE `session_family_revocation` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `settlement_record`
--

DROP TABLE IF EXISTS `settlement_record`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `settlement_record` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  `business_event_id` varchar(160) NOT NULL,
  `kind` varchar(32) NOT NULL COMMENT '见 SettlementCommand.SettlementKind',
  `aggregate_type` varchar(32) NOT NULL,
  `aggregate_id` binary(16) NOT NULL,
  `payer_account_id` binary(16) DEFAULT NULL,
  `payee_account_id` binary(16) DEFAULT NULL,
  `amount_minor` bigint NOT NULL,
  `currency` char(3) NOT NULL,
  `state` varchar(24) NOT NULL COMMENT 'REQUESTED/APPLIED/FAILED/COMPENSATED',
  `trace_id` varchar(64) DEFAULT NULL,
  `requested_at` datetime(6) NOT NULL,
  `applied_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本，域初始为 0',
  `operator_id` binary(16) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_settlement_event` (`business_event_id`),
  UNIQUE KEY `uk_settlement_unique_key` (`tenant_id`,`aggregate_id`,`kind`),
  KEY `idx_settlement_aggregate` (`aggregate_type`,`aggregate_id`,`kind`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='业务结算状态，与账本分录分离但对账';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `settlement_record`
--

LOCK TABLES `settlement_record` WRITE;
/*!40000 ALTER TABLE `settlement_record` DISABLE KEYS */;
/*!40000 ALTER TABLE `settlement_record` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `share_grant`
--

DROP TABLE IF EXISTS `share_grant`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `share_grant` (
  `grant_id` binary(16) NOT NULL,
  `token` binary(16) NOT NULL COMMENT '不透明随机令牌：本身不编码 contentId，映射只存本表',
  `tenant_id` bigint NOT NULL,
  `content_id` binary(16) NOT NULL,
  `created_by` binary(16) NOT NULL,
  `policy_version_at_issue` bigint NOT NULL COMMENT '签发时的学校策略版本：策略一变即可整体作废旧链接',
  `issued_at` datetime(6) NOT NULL,
  `expires_at` datetime(6) NOT NULL COMMENT '有效期不得超过 30 天（聚合不变式）',
  `revoked_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`grant_id`),
  UNIQUE KEY `uk_share_grant_token` (`token`),
  KEY `idx_share_grant_content` (`tenant_id`,`content_id`,`revoked_at`),
  KEY `idx_share_grant_policy` (`tenant_id`,`policy_version_at_issue`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：兑换时仍会再过一次策略，令牌只回答链接指向哪条内容';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `share_grant`
--

LOCK TABLES `share_grant` WRITE;
/*!40000 ALTER TABLE `share_grant` DISABLE KEYS */;
/*!40000 ALTER TABLE `share_grant` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `sms_verification_code`
--

DROP TABLE IF EXISTS `sms_verification_code`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sms_verification_code` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `phone_hmac_index` char(64) NOT NULL COMMENT '只存 HMAC 索引，明文手机号不入库',
  `code_digest` varbinary(256) NOT NULL COMMENT '验证码摘要，防拖库后直接可用',
  `purpose` varchar(24) NOT NULL COMMENT 'LOGIN/REGISTER/RESET_PASSWORD/BIND_DEVICE',
  `state` varchar(16) NOT NULL COMMENT 'SENT/VERIFIED/EXPIRED/CONSUMED/INVALIDATED',
  `attempts` int NOT NULL DEFAULT '0',
  `max_attempts` int NOT NULL DEFAULT '5',
  `sent_at` datetime(6) NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `verified_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_sms_lookup` (`tenant_id`,`phone_hmac_index`,`purpose`,`state`),
  KEY `idx_sms_expiry` (`expires_at`,`state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：一次性消费（CONSUMED），同一码不得二次验证';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `sms_verification_code`
--

LOCK TABLES `sms_verification_code` WRITE;
/*!40000 ALTER TABLE `sms_verification_code` DISABLE KEYS */;
/*!40000 ALTER TABLE `sms_verification_code` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `stats_counter`
--

DROP TABLE IF EXISTS `stats_counter`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `stats_counter` (
  `tenant_id` bigint NOT NULL,
  `subject_type` varchar(24) NOT NULL COMMENT 'CONTENT/USER/BOARD/ORDER/MEDIA',
  `subject_id` binary(16) NOT NULL,
  `metric` varchar(32) NOT NULL,
  `value` bigint NOT NULL DEFAULT '0',
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`tenant_id`,`subject_id`,`metric`),
  KEY `idx_stats_subject` (`subject_type`,`subject_id`,`metric`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：计数由事实表异步对账派生，禁止读改写';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `stats_counter`
--

LOCK TABLES `stats_counter` WRITE;
/*!40000 ALTER TABLE `stats_counter` DISABLE KEYS */;
/*!40000 ALTER TABLE `stats_counter` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `student_verification`
--

DROP TABLE IF EXISTS `student_verification`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `student_verification` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `account_id` binary(16) NOT NULL,
  `status` varchar(16) NOT NULL COMMENT 'PENDING/VERIFIED/REJECTED/EXPIRED/REVOKED',
  `verification_type` varchar(32) NOT NULL COMMENT 'STUDENT_ID/Education_Record/OCR_MANUAL',
  `verification_source` varchar(32) NOT NULL COMMENT 'SELF_APPLY/REGISTRY_IMPORT/ADMIN_GRANT',
  `student_number_digest` varbinary(512) NOT NULL COMMENT '学号密文',
  `student_number_hmac` char(64) NOT NULL COMMENT 'HMAC 索引，同校唯一',
  `evidence_object_key` varchar(256) DEFAULT NULL COMMENT '证明材料走独立 ACL，只有签名 URL 可见',
  `applied_at` datetime(6) NOT NULL,
  `review_deadline_at` datetime(6) DEFAULT NULL COMMENT '审核时限：到期未审自动降级，不能靠人工记着',
  `verified_at` datetime(6) DEFAULT NULL,
  `expires_at` datetime(6) DEFAULT NULL,
  `revoked_at` datetime(6) DEFAULT NULL,
  `revoked_by` binary(16) DEFAULT NULL,
  `revoke_reason` varchar(512) DEFAULT NULL,
  `reviewer_id` binary(16) DEFAULT NULL,
  `reviewed_at` datetime(6) DEFAULT NULL,
  `review_reason` varchar(512) DEFAULT NULL,
  `policy_version` bigint NOT NULL DEFAULT '1',
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_verification_number` (`tenant_id`,`student_number_hmac`),
  KEY `idx_verification_account` (`account_id`,`status`),
  KEY `idx_verification_tenant` (`tenant_id`,`status`),
  KEY `idx_verification_deadline` (`review_deadline_at`,`status`),
  KEY `idx_verification_review_queue` (`tenant_id`,`status`,`applied_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：认证状态历史不得覆盖，驳回/撤销保留原记录';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `student_verification`
--

LOCK TABLES `student_verification` WRITE;
/*!40000 ALTER TABLE `student_verification` DISABLE KEYS */;
/*!40000 ALTER TABLE `student_verification` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `teacher`
--

DROP TABLE IF EXISTS `teacher`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `teacher` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `display_name` varchar(64) NOT NULL,
  `department` varchar(96) DEFAULT NULL,
  `external_ref_ciphertext` varbinary(512) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_teacher_tenant` (`tenant_id`,`display_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `teacher`
--

LOCK TABLES `teacher` WRITE;
/*!40000 ALTER TABLE `teacher` DISABLE KEYS */;
/*!40000 ALTER TABLE `teacher` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `tenant_membership`
--

DROP TABLE IF EXISTS `tenant_membership`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `tenant_membership` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL COMMENT '被授权可访问的学校',
  `account_id` binary(16) NOT NULL,
  `role` varchar(32) NOT NULL COMMENT 'STUDENT/MODERATOR/SCHOOL_ADMIN/PLATFORM_ADMIN/FINANCE_OPERATOR',
  `tenant_version` bigint NOT NULL DEFAULT '1' COMMENT '该账号-学校关系的版本；切校/撤权 +1',
  `status` varchar(24) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/REVOKED/SUSPENDED',
  `platform_wide` tinyint(1) NOT NULL DEFAULT '0' COMMENT '平台级视图：仅 PLATFORM_ADMIN，且不与具体学校混淆',
  `status_reason` varchar(512) DEFAULT NULL,
  `granted_by` binary(16) DEFAULT NULL,
  `granted_at` datetime(6) NOT NULL,
  `revoked_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_membership` (`tenant_id`,`account_id`,`role`),
  KEY `idx_membership_account` (`account_id`),
  KEY `idx_membership_tenant` (`tenant_id`),
  KEY `idx_membership_status` (`tenant_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：切校与角色判定的唯一依据';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `tenant_membership`
--

LOCK TABLES `tenant_membership` WRITE;
/*!40000 ALTER TABLE `tenant_membership` DISABLE KEYS */;
/*!40000 ALTER TABLE `tenant_membership` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `token_revocation`
--

DROP TABLE IF EXISTS `token_revocation`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `token_revocation` (
  `token_id` varchar(64) NOT NULL COMMENT 'access 令牌的 jti',
  `tenant_id` bigint DEFAULT NULL COMMENT '签发时的安全租户，仅用于审计归属',
  `account_id` binary(16) DEFAULT NULL,
  `reason` varchar(32) NOT NULL COMMENT 'LOGOUT/DEVICE_REVOKED/ACCOUNT_DISABLED/PASSWORD_ROTATED/TENANT_SWITCH/FAMILY_REPLAY',
  `revoked_at` datetime(6) NOT NULL,
  `not_after` datetime(6) NOT NULL COMMENT '等于令牌自身过期时刻，到期条目可回收',
  PRIMARY KEY (`token_id`),
  KEY `idx_revocation_expiry` (`not_after`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='GLOBAL：撤销查询只按 jti，不允许被租户收窄（否则跨设备登出失效）';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `token_revocation`
--

LOCK TABLES `token_revocation` WRITE;
/*!40000 ALTER TABLE `token_revocation` DISABLE KEYS */;
/*!40000 ALTER TABLE `token_revocation` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `topic`
--

DROP TABLE IF EXISTS `topic`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `topic` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `name` varchar(64) NOT NULL,
  `state` varchar(16) NOT NULL DEFAULT 'ACTIVE',
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_topic_name` (`tenant_id`,`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `topic`
--

LOCK TABLES `topic` WRITE;
/*!40000 ALTER TABLE `topic` DISABLE KEYS */;
/*!40000 ALTER TABLE `topic` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `trade_order_move`
--

DROP TABLE IF EXISTS `trade_order_move`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `trade_order_move` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `aggregate_type` varchar(32) NOT NULL COMMENT 'secondhand_order/errand_order',
  `aggregate_id` binary(16) NOT NULL,
  `action` varchar(64) NOT NULL,
  `order_state_from` varchar(32) NOT NULL,
  `order_state_to` varchar(32) NOT NULL,
  `payment_state_from` varchar(32) NOT NULL,
  `payment_state_to` varchar(32) NOT NULL,
  `shipping_state_from` varchar(32) DEFAULT NULL COMMENT '跑腿订单不建模物流轴，允许 NULL',
  `shipping_state_to` varchar(32) DEFAULT NULL,
  `escrow_state_from` varchar(32) DEFAULT NULL COMMENT '跑腿订单不建模担保轴，允许 NULL',
  `escrow_state_to` varchar(32) DEFAULT NULL,
  `settlement_state_from` varchar(32) NOT NULL,
  `settlement_state_to` varchar(32) NOT NULL,
  `operator_id` binary(16) NOT NULL,
  `operator_role` varchar(32) NOT NULL,
  `reason` varchar(512) NOT NULL,
  `approval_ref` varchar(128) DEFAULT NULL COMMENT '管理员/系统强制迁移的审批或裁决引用',
  `moved_at` datetime(6) NOT NULL,
  `to_version` bigint NOT NULL,
  `trace_id` varchar(64) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_trade_move_aggregate` (`aggregate_type`,`aggregate_id`,`moved_at`),
  KEY `idx_trade_move_tenant` (`tenant_id`,`moved_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED append-only：发货后为什么被退款、放款谁批的，由本表回答';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `trade_order_move`
--

LOCK TABLES `trade_order_move` WRITE;
/*!40000 ALTER TABLE `trade_order_move` DISABLE KEYS */;
/*!40000 ALTER TABLE `trade_order_move` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `user_profile_privacy`
--

DROP TABLE IF EXISTS `user_profile_privacy`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `user_profile_privacy` (
  `account_id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `show_homepage_to` varchar(24) NOT NULL COMMENT 'ANYONE/SAME_SCHOOL/VERIFIED/FOLLOWERS',
  `show_online_status` tinyint(1) NOT NULL DEFAULT '1',
  `show_history_to` varchar(24) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`account_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED：主页隐私服务端闭环，不依赖前端自觉';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `user_profile_privacy`
--

LOCK TABLES `user_profile_privacy` WRITE;
/*!40000 ALTER TABLE `user_profile_privacy` DISABLE KEYS */;
/*!40000 ALTER TABLE `user_profile_privacy` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `vip_subscription`
--

DROP TABLE IF EXISTS `vip_subscription`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `vip_subscription` (
  `id` binary(16) NOT NULL,
  `tenant_id` bigint NOT NULL,
  `account_id` binary(16) NOT NULL,
  `plan` varchar(32) NOT NULL,
  `state` varchar(16) NOT NULL COMMENT 'ACTIVE/GRACE/CANCELLED/EXPIRED/REFUNDED',
  `started_at` datetime(6) NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `auto_renew` tinyint(1) NOT NULL DEFAULT '0',
  `payment_order_id` binary(16) DEFAULT NULL COMMENT '续费与退款归属必须指向原支付订单',
  `version` bigint NOT NULL DEFAULT '1',
  PRIMARY KEY (`id`),
  KEY `idx_vip_account` (`account_id`,`state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='TENANT_OWNED';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `vip_subscription`
--

LOCK TABLES `vip_subscription` WRITE;
/*!40000 ALTER TABLE `vip_subscription` DISABLE KEYS */;
/*!40000 ALTER TABLE `vip_subscription` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `wallet_account`
--

DROP TABLE IF EXISTS `wallet_account`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `wallet_account` (
  `account_id` binary(16) NOT NULL COMMENT '与 ledger_account(kind=USER_WALLET) 一对一',
  `tenant_id` bigint NOT NULL,
  `wallet_ledger_id` binary(16) NOT NULL,
  `available_minor` bigint NOT NULL DEFAULT '0',
  `frozen_minor` bigint NOT NULL DEFAULT '0',
  `version` bigint NOT NULL DEFAULT '1',
  `updated_at` datetime(6) NOT NULL,
  `last_business_event_id` varchar(160) DEFAULT NULL COMMENT '最后一次推进本投影的业务事件（诊断用）',
  PRIMARY KEY (`account_id`),
  KEY `idx_wallet_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='CAS(version) 更新；Redis 只做限流与加速，不作余额事实';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `wallet_account`
--

LOCK TABLES `wallet_account` WRITE;
/*!40000 ALTER TABLE `wallet_account` DISABLE KEYS */;
/*!40000 ALTER TABLE `wallet_account` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `wallet_projection_receipt`
--

DROP TABLE IF EXISTS `wallet_projection_receipt`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `wallet_projection_receipt` (
  `account_id` binary(16) NOT NULL COMMENT '钱包读模型账户 = ledger_account 主键',
  `business_event_id` varchar(160) NOT NULL COMMENT '已推进该钱包的业务事实',
  `tenant_id` bigint DEFAULT NULL,
  `operation` varchar(16) NOT NULL COMMENT 'CREDIT/DEBIT/FREEZE/UNFREEZE',
  `amount_minor` bigint NOT NULL,
  `currency` char(3) NOT NULL,
  `applied_at` datetime(6) NOT NULL,
  PRIMARY KEY (`account_id`,`business_event_id`),
  KEY `idx_wallet_receipt_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='钱包投影回执：同一业务事实对同一钱包只投影一次';
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `wallet_projection_receipt`
--

LOCK TABLES `wallet_projection_receipt` WRITE;
/*!40000 ALTER TABLE `wallet_projection_receipt` DISABLE KEYS */;
/*!40000 ALTER TABLE `wallet_projection_receipt` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Dumping events for database 'feige_campus_v2'
--

--
-- Dumping routines for database 'feige_campus_v2'
--
SET @@SESSION.SQL_LOG_BIN = @MYSQLDUMP_TEMP_LOG_BIN;
/*!40103 SET TIME_ZONE=@OLD_TIME_ZONE */;

/*!40101 SET SQL_MODE=@OLD_SQL_MODE */;
/*!40014 SET FOREIGN_KEY_CHECKS=@OLD_FOREIGN_KEY_CHECKS */;
/*!40014 SET UNIQUE_CHECKS=@OLD_UNIQUE_CHECKS */;
/*!40101 SET CHARACTER_SET_CLIENT=@OLD_CHARACTER_SET_CLIENT */;
/*!40101 SET CHARACTER_SET_RESULTS=@OLD_CHARACTER_SET_RESULTS */;
/*!40101 SET COLLATION_CONNECTION=@OLD_COLLATION_CONNECTION */;
/*!40111 SET SQL_NOTES=@OLD_SQL_NOTES */;

-- Dump completed on 2026-09-28  6:30:34
