package com.feige.service.domain.payment.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.payment.entity.PayConfig;

public interface PayConfigService extends IService<PayConfig> {

    /**
     * 获取指定类型的支付配置
     */
    PayConfig getConfig(String configType);

    /**
     * 保存支付配置（新增或更新）
     */
    PayConfig saveConfig(PayConfig config);

    /**
     * 获取当前启用的支付方式
     */
    String getActivePayway();

    /**
     * SVC-038修复: 从 PayConfig 表读取 VIP 价格
     * 配置类型为 "vip"，价格以 JSON 格式存储在 private_key_content 字段
     * JSON 格式: {"1":9.90, "2":25.90, "3":88.00}
     * @return BigDecimal[4]，索引 1=月卡, 2=季卡, 3=年卡（索引 0 未使用）
     */
    java.math.BigDecimal[] getVipPrices();
}
