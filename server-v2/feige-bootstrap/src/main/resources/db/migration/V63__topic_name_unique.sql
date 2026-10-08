-- V63: 话题名唯一约束——防并发创建产生重名话题。
--
-- 背景：createIfActiveAbsent 用"先查后插"做幂等，但并发窗口内两个请求可能同时
-- 通过 findActiveByName 的空检查、各自 INSERT 一行同名话题。加唯一键后：
-- 后到者的 INSERT 撞 uk → DuplicateKeyException → 适配器捕获读回既有行（幂等语义不变）。
-- 存量数据：staging 仅 5 条种子话题无重名，可直接加约束。

ALTER TABLE topic
    ADD UNIQUE KEY uk_topic_tenant_name (tenant_id, name);
