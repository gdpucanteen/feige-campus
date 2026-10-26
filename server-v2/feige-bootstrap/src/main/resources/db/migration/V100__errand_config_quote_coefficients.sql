-- V100__errand_config_quote_coefficients.sql
-- P0-3 悬赏建议价（对标美团计价器的校园口径）：建议价系数进配置中心（仓库铁律：策略参数禁止硬编码）。
--   * quote_base_fee_minor：起步价（分）；quote_per_km_fee_minor：每计费公里加价（分）。
--   * 建议价 = clamp(起步价 + ceil(距离米/1000) * 每公里价, 起送价, 上限)——静态系数 V1 公式，
--     不做动态溢价（校园需求波峰绑课表可预测，溢价伤学生且监管观感差，见 PM 报告第 6 节）。
--   * 仅参考引导：下单闸门（费用区间）不变，悬赏自主定价保留。
-- 存量行回填 ¥3 起步 / ¥1 每公里（校园封闭场景常见中位口径），回填后撤默认。

ALTER TABLE errand_fulfillment_config
    ADD COLUMN quote_base_fee_minor INT NOT NULL DEFAULT 300 COMMENT '建议价起步价（分）',
    ADD COLUMN quote_per_km_fee_minor INT NOT NULL DEFAULT 100 COMMENT '建议价每计费公里加价（分）';

ALTER TABLE errand_fulfillment_config
    ALTER COLUMN quote_base_fee_minor DROP DEFAULT,
    ALTER COLUMN quote_per_km_fee_minor DROP DEFAULT;
