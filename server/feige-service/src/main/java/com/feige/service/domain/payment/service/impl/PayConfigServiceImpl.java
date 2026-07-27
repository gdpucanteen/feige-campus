package com.feige.service.domain.payment.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.domain.payment.entity.PayConfig;
import com.feige.service.domain.payment.mapper.PayConfigMapper;
import com.feige.service.domain.payment.service.PayConfigService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class PayConfigServiceImpl extends ServiceImpl<PayConfigMapper, PayConfig>
        implements PayConfigService {

    @Override
    public PayConfig getConfig(String configType) {
        return getOne(new LambdaQueryWrapper<PayConfig>()
                .eq(PayConfig::getConfigType, configType)
                .orderByDesc(PayConfig::getUpdateTime), false);
    }

    @Override
    public PayConfig saveConfig(PayConfig config) {
        PayConfig existing = getConfig(config.getConfigType());
        if (existing != null) {
            config.setId(existing.getId());
            updateById(config);
        } else {
            save(config);
        }
        return config;
    }

    @Override
    public String getActivePayway() {
        PayConfig wechat = getConfig("wechat");
        // Bug修复: getEnabled()为null时避免自动拆箱NPE
        if (wechat != null && Integer.valueOf(1).equals(wechat.getEnabled())) {
            return "wechat";
        }
        PayConfig tianque = getConfig("tianque");
        // Bug修复: getEnabled()为null时避免自动拆箱NPE
        if (tianque != null && Integer.valueOf(1).equals(tianque.getEnabled())) {
            return "tianque";
        }
        return "wechat"; // 默认
    }
}
