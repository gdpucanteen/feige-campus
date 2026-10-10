-- V78: 校区坐标（小程序"定位到校"就近校区检测）。
--
-- 背景：注册页在用户拿到令牌之前就要选校区，小程序端要按定位做就近校区匹配，
-- 两件事都需要每个校区的经纬度。此前 school 表只有名称与状态，客户端要么写死
-- 校区清单要么无从选起。本迁移给 school 补两个可空坐标列：
--   * 纯 ALTER（V21/V54 先例）：不建新表、不动既有行，无需 schema_catalog 登记；
--   * NULL = 未配置坐标：存量校区与不便公开坐标的校区都不发坐标格，
--     客户端按"无坐标不参与就近检测"降级，不伪装成 (0, 0)；
--   * 精度 DECIMAL(9,6)（约 0.11 米）：校园级就近检测绰绰有余，管理端录入与
--     聚合层归一到 6 位小数，避免浮点经纬度往返漂移；
--   * 读写唯一入口是管理端校区管理（POST/PUT /api/v2/admin/campuses），
--     公开侧 GET /api/v2/campuses 只出 ACTIVE 校区的 ID/名称/坐标。

ALTER TABLE school
    ADD COLUMN latitude DECIMAL(9, 6) NULL COMMENT '纬度（小程序就近校区检测）；NULL = 未配置',
    ADD COLUMN longitude DECIMAL(9, 6) NULL COMMENT '校区坐标（小程序就近校区检测）；NULL = 未配置';
