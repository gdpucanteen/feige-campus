package com.feige.service.domain.payment.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.domain.payment.entity.PayConfig;
import com.feige.service.domain.payment.mapper.PayConfigMapper;
import com.feige.service.domain.payment.service.PayConfigService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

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

    /**
     * SVC-038修复: 从 PayConfig 表读取 VIP 价格
     * 配置类型 "vip"，JSON 存储在 private_key_content 字段
     * 格式: {"1":9.90, "2":25.90, "3":88.00}
     * 无配置时回退到默认价格
     */
    @Override
    public BigDecimal[] getVipPrices() {
        // 默认价格
        BigDecimal[] prices = {
            BigDecimal.ZERO,
            new BigDecimal("9.90"),    // 月卡
            new BigDecimal("25.90"),   // 季卡
            new BigDecimal("88.00")    // 年卡
        };
        try {
            PayConfig config = getConfig("vip");
            if (config != null && config.getPrivateKeyContent() != null && !config.getPrivateKeyContent().isEmpty()) {
                com.fasterxml.jackson.databind.JsonNode node =
                        new com.fasterxml.jackson.databind.ObjectMapper().readTree(config.getPrivateKeyContent());
                for (int i = 1; i <= 3; i++) {
                    if (node.has(String.valueOf(i))) {
                        prices[i] = node.get(String.valueOf(i)).decimalValue();
                    }
                }
                // A1(可观测性审计)修复: private_key_content 列同时被 DynamicPayConfigManager 当作
                // 微信支付私钥/证书材料解析，原文严禁落日志（dev profile com.feige=DEBUG 必然输出）。
                // 仅输出字段数/长度与前4位掩码，任何情况下不打印 privateKeyContent 原文。
                String vipPriceContent = config.getPrivateKeyContent();
                log.debug("从PayConfig表读取VIP价格成功: fields={}, contentLen={}, preview={}****",
                        node.size(), vipPriceContent.length(),
                        vipPriceContent.substring(0, Math.min(4, vipPriceContent.length())));
            }
        } catch (Exception e) {
            log.warn("读取VIP价格配置失败, 使用默认值: {}", e.getMessage());
        }
        return prices;
    }
}
