-- =====================================================
-- 03_page_builder_migration.sql
-- 页面编辑器 — DIY页面模板表
-- 适配 MySQL 8.4 LTS
-- =====================================================

-- 使用 IF NOT EXISTS 避免重复创建
CREATE TABLE IF NOT EXISTS `bbs_page_template` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `page_name`   VARCHAR(100) NOT NULL COMMENT '页面名称',
    `page_key`    VARCHAR(100) NOT NULL COMMENT '页面唯一标识',
    `page_type`   TINYINT      NOT NULL DEFAULT 1 COMMENT '页面类型: 0-首页, 1-自定义页, 2-活动页',
    `schema`      LONGTEXT     NULL     COMMENT '页面JSON Schema (组件树)',
    `status`      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态: 0-草稿, 1-已发布',
    `create_by`   VARCHAR(64)  NULL     COMMENT '创建人ID',
    `update_by`   VARCHAR(64)  NULL     COMMENT '更新人ID',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0-未删除, 1-已删除',
    `version`     INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_page_key` (`page_key`),
    KEY `idx_status` (`status`),
    KEY `idx_page_type` (`page_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='DIY页面模板表';

-- 插入默认首页模板
INSERT INTO `bbs_page_template` (`page_name`, `page_key`, `page_type`, `schema`, `status`, `create_by`)
SELECT '首页', 'home', 0, '[
  {"id":"block_1","type":"search-bar","props":{"placeholder":"搜索帖子、商品...","bgColor":"#f5f5f5","textColor":"#999999","borderRadius":20}},
  {"id":"block_2","type":"carousel","props":{"images":[],"height":160,"borderRadius":8,"interval":3000,"autoplay":true}},
  {"id":"block_3","type":"grid","props":{"columns":4,"items":[{"icon":"🎒","text":"跑腿","url":"/package_errand/pages/errand-list/index"},{"icon":"🎉","text":"组局","url":"/package_trade/pages/party-list/index"},{"icon":"🛍️","text":"二手","url":"/package_trade/pages/secondhand/index"},{"icon":"📝","text":"发帖","url":"/pages/publish/index"}],"bgColor":"#ffffff"}},
  {"id":"block_4","type":"notice","props":{"text":"欢迎使用肥哥校园！","bgColor":"#fff7e6","textColor":"#fa8c16","icon":"📢"}},
  {"id":"block_5","type":"tab-bar","props":{"tabs":["最新","热门","关注"],"activeColor":"#4f46e5","inactiveColor":"#999999"}},
  {"id":"block_6","type":"post-list","props":{"plateId":"","pageSize":10,"layout":"waterfall","showAuthor":true,"showStats":true}}
]', 1, 'system'
WHERE NOT EXISTS (SELECT 1 FROM `bbs_page_template` WHERE `page_key` = 'home');
