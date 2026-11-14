-- V156：板块描述落列。
--
-- 契约 Board/BoardCreateRequest 自 V7 起就声明了 description（maxLength 200），但 board 表
-- 一直没有这一列：服务端对非空值 400、管理端表单不发、列表那格恒为"未下发"。
-- 结果是"板块介绍"这个最容易被管理员填写的字段根本设不了。
--
-- 可空：历史板块没有描述，NULL 即"未填"，客户端有值才渲染，不补造数据。
ALTER TABLE board
    ADD COLUMN description VARCHAR(200) NULL COMMENT '板块描述（客户端板块卡片副标题）；NULL=未填'
    AFTER name;
