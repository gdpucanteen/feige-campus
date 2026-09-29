-- U43: 回滚 V43 的幂等守卫结构。
-- 注意：V43 把存量孤儿发布单归档为 ROLLED_BACK 属数据转换，本回滚不恢复这些行
-- （它们在无 worker 的旧管线下永远不会被处理）。仅删除守卫列与唯一键。

ALTER TABLE page_release
    DROP KEY uk_page_release_active,
    DROP COLUMN active_token;
