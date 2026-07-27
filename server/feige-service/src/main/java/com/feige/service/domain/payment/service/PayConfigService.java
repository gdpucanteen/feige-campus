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
}
