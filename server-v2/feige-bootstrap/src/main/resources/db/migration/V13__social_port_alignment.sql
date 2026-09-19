-- =====================================================================================
-- V13 社交端口与表结构的对齐（social 适配器轮）
--
-- 起因与 V9 相同：V1 建表时按"看起来够用的列"，真要写 jOOQ 端口适配器时聚合/端口契约
-- 在三张表上找不到落点。本迁移只补齐落点，不改既有列的语义；不新建表，
-- 因此 schema_catalog 不新增登记（三条 ALTER 都落在已登记的表上，也无新 *_ciphertext 列）。
--
-- 编号依赖：V12（content 侧 content_fact/share_grant）须先于本迁移存在；
-- 若 V12 尚未落库，Flyway 会按版本号顺序等待，不得跳版本执行。
-- =====================================================================================

-- ---------------------------------------------------------------- content_report
-- 端口契约（ReportRepository）要求"重复举报由 (reporter, targetType, targetId) 唯一索引挡掉"，
-- V1 只建了 idx_report_state，同一个人并发重复举报会落两行，折叠阈值按去重人数计算虽不出错，
-- 但"同人对同一目标只留一条举报事实"的幂等语义必须有唯一索引兜底（先查后插挡不住并发）。
-- V2 库尚未投产、无历史数据，直接加唯一键是安全的；带历史数据的环境须先人工去重再执行。
ALTER TABLE content_report
    ADD UNIQUE KEY uk_report_reporter (reporter_id, target_type, target_id);

-- ---------------------------------------------------------------- notification
-- 三个缺口：
--   1) event_id：IdempotentNotificationPort 的 findByEventId（事件级 Inbox 去重）在 V1 无落点。
--      同一事件扇出给多个收件人是多行，因此是普通索引不是唯一键；
--      唯一性由 (recipient_id, dedupe_key) 的业务级唯一键承担。
--   2) actor_id / content_id / exposed_actor_id：Notification 聚合重建的必填字段
--      （非 SYSTEM 动作必须有 actor；COMMENT/REPLY 必须能追溯 contentId），V1 只有 dedupe_key
--      里的一段文本，反解不出聚合。全部可空：SYSTEM 通知与无内容动作保持 NULL。
--   3) idx_notification_scope：findByScope 按 dedupe_key 等值查找；联合唯一键
--      (recipient_id, dedupe_key) 的首列是 recipient_id，单独按 dedupe_key 查用不上它。
ALTER TABLE notification
    ADD COLUMN event_id         VARCHAR(160) NULL COMMENT '稳定事件 ID（Inbox 去重），同一事件扇出多行共享' AFTER dedupe_key,
    ADD COLUMN actor_id         BINARY(16)   NULL COMMENT '操作者；SYSTEM 通知为 NULL' AFTER kind,
    ADD COLUMN content_id       BINARY(16)   NULL COMMENT '评论类通知追溯的内容；其余为 NULL' AFTER actor_id,
    ADD COLUMN exposed_actor_id BINARY(16)   NULL COMMENT '对外展示的操作者标识（匿名时为别名）' AFTER content_id,
    ADD KEY idx_notification_event (event_id),
    ADD KEY idx_notification_scope (dedupe_key);

-- ---------------------------------------------------------------- direct_message
-- 三个缺口：
--   1) client_message_id VARCHAR(64) 存不下服务端作用域幂等键
--      （"dm:<actorUUID>:dm.send:<convUUID>:<clientKey>" 约 110+ 字符，弱网重试写入会直接溢出）。
--      放宽到 191（utf8mb4 索引 767 字节限制内的最大等值键宽），并补独立索引供 findByScope 使用。
--   2) quoted_content_id：DirectMessage.quotedContentId（"引用内容，投递前按收件人重判"）在 V1
--      无落点；media_id 语义是媒体对象引用，不得挪用。
--   3) 乐观锁：direct_message 没有也不加 version 列——消息的一次性状态迁移
--      （delivered/read/recalled 各恰好一次）本身就是可比较的状态，
--      适配器用 (delivered_at IS NOT NULL) + (read_at IS NOT NULL) + (recalled_at IS NOT NULL)
--      的派生计数实现 CAS（见 JooqDirectMessageRepository），不引入第二个真源。
ALTER TABLE direct_message
    MODIFY COLUMN client_message_id VARCHAR(191) NOT NULL COMMENT '服务端作用域幂等键（会话+发送者+客户端键），弱网重试不产生第二条事实',
    ADD COLUMN quoted_content_id BINARY(16) NULL COMMENT '被引用内容；投递前必须对收件人重新过访问判定' AFTER body_ciphertext,
    ADD KEY idx_message_scope (client_message_id);
