package com.feige.service.domain.user.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Set;

/**
 * T2.2: 虚拟支付合规服务 — 判定虚拟/实物商品，路由到对应支付通道。
 *
 * <p>虚拟商品（VIP/AI积分/赞赏）走微信虚拟支付合规通道，
 * 实物商品（二手/跑腿/组局）走普通微信支付。
 *
 * <p>铁律：不留双轨，虚拟商品走合规通道，普通支付路径中虚拟商品零残留。
 */
@Slf4j
@Service
public class VirtualPaymentComplianceService {

    /** 虚拟商品 bizType 集合 — 走微信虚拟支付合规通道 */
    private static final Set<String> VIRTUAL_BIZ_TYPES = Set.of("vip", "ai_token", "admire");

    /** 实物商品 bizType 集合 — 走普通微信支付 */
    private static final Set<String> PHYSICAL_BIZ_TYPES = Set.of("secondhand", "errand", "party");

    /**
     * 检查 bizType 是否为虚拟商品（需走合规通道）。
     *
     * @param bizType 业务类型
     * @return true 如果是虚拟商品
     */
    public boolean isVirtual(String bizType) {
        if (bizType == null) {
            return false;
        }
        return VIRTUAL_BIZ_TYPES.contains(bizType);
    }

    /**
     * 检查 bizType 是否为实物商品。
     *
     * @param bizType 业务类型
     * @return true 如果是实物商品
     */
    public boolean isPhysical(String bizType) {
        if (bizType == null) {
            return false;
        }
        return PHYSICAL_BIZ_TYPES.contains(bizType);
    }

    /**
     * 获取支付通道类型。
     *
     * @param bizType 业务类型
     * @return "virtual" 或 "physical"
     */
    public String getPaymentChannel(String bizType) {
        if (isVirtual(bizType)) {
            return "virtual";
        }
        return "physical";
    }
}
