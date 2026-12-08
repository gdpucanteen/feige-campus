package com.feige.v2.money.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.domain.payment.PaymentChannel;

/**
 * "租户 + 渠道 → 商户号"的正向路由：下单时把收单主体钉进 {@code PaymentOrder.merchantId}。
 *
 * <p>它必须是<b>函数</b>，所以这里不接受"从商户号→租户映射里挑一个"：一个租户合法地可以挂多个
 * 商户号（不同收单主体），反查会退化成"取遍历到的第一个"，而那笔钱就进错了收单主体——商户号一旦
 * 进单，回调侧用 {@code Objects.equals(order.merchantId(), callback.merchantId())} 做拒收判据，
 * 选错商户号的直接后果是真实收款永远对不上账。因此配置必须<b>逐租户显式选定</b>，
 * 未选定就 503（{@code CAPABILITY_NOT_CONFIGURED}），绝不猜。
 *
 * <p>路由与回调归属（{@code merchantTenants}）是同一批事实的两个方向，允许各配一套就会漂移：
 * 构造时强制两者互相印证——路由选中的商户号必须已在 {@code merchantTenants} 里钉给同一个租户，
 * 否则启动即失败。理由：只配正向 = 订单能建但回调永远无法归属（钱收了却进不了账）；
 * 只配反向 = 回调进得来却建不了单。两种半配置都比"直接不起不来"更难查。
 */
public record MerchantRouting(Map<Long, Map<PaymentChannel, String>> byTenant) {

    public MerchantRouting {
        Objects.requireNonNull(byTenant, "byTenant");
        Map<Long, Map<PaymentChannel, String>> cleaned = new LinkedHashMap<>();
        byTenant.forEach((tenant, perChannel) -> {
            if (tenant == null || tenant <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("商户号路由的租户必须为正，收到 " + tenant);
            }
            Objects.requireNonNull(perChannel, "perChannel");
            Map<PaymentChannel, String> channels = new LinkedHashMap<>();
            perChannel.forEach((channel, merchantId) -> {
                Objects.requireNonNull(channel, "渠道");
                String merchant = merchantId == null ? "" : merchantId.trim();
                if (merchant.isEmpty()) {
                    throw ErrorCode.VALIDATION_FAILED.of("租户 " + tenant + " 的 " + channel + " 路由缺少商户号");
                }
                channels.put(channel, merchant);
            });
            if (channels.isEmpty()) {
                throw ErrorCode.VALIDATION_FAILED.of("租户 " + tenant + " 的商户号路由是空的：删掉该条目或补上渠道");
            }
            cleaned.put(tenant, Map.copyOf(channels));
        });
        byTenant = Map.copyOf(cleaned);
    }

    /**
     * 用微信侧的商户号选择表构造路由。
     *
     * <p>微信主渠道与备用渠道共用同一个商户号：{@code WechatPayGateway.supports} 同时受理两个枚举位，
     * 而整个网关只持有 {@code V2WechatPayProperties} 里那一份证书与商户号——备用是另一条路由，
     * 不是另一个收单主体。渠道真正各自独立时（例如接入天阙）再按渠道分别配置。
     *
     * @param merchantTenants    商户号 → 租户（回调归属钉扎，见 {@code MoneyConfiguration}）
     * @param wechatMerchants    租户 → 该租户下单使用的微信商户号
     * @throws com.feige.v2.kernel.error.V2Exception 两个方向不一致（正向选了未钉扎的商户号、
     *                                              或钉扎给别的租户）
     */
    public static MerchantRouting forWechatFamily(Map<String, Long> merchantTenants,
                                                  Map<Long, String> wechatMerchants) {
        Objects.requireNonNull(merchantTenants, "merchantTenants");
        Objects.requireNonNull(wechatMerchants, "wechatMerchants");
        // 反向表也去空白：一致性校验比的是"同一个商户号"，两边各留一种写法就比不出东西。
        Map<String, Long> pinned = new LinkedHashMap<>();
        merchantTenants.forEach((merchant, tenant) -> {
            String key = merchant == null ? "" : merchant.trim();
            if (!key.isEmpty()) {
                pinned.put(key, tenant);
            }
        });
        Map<Long, Map<PaymentChannel, String>> routing = new LinkedHashMap<>();
        wechatMerchants.forEach((tenant, rawMerchant) -> {
            String merchant = rawMerchant == null ? "" : rawMerchant.trim();
            Long pinnedTenant = pinned.get(merchant);
            if (merchant.isEmpty() || pinnedTenant == null) {
                throw ErrorCode.VALIDATION_FAILED.of("租户 " + tenant + " 选定的微信商户号 " + merchant
                        + " 没有登记在 feige.v2.payment.wechat.merchant-tenants 里：订单能建但回调无法归属");
            }
            if (!pinnedTenant.equals(tenant)) {
                throw ErrorCode.VALIDATION_FAILED.of("商户号 " + merchant + " 归属租户 " + pinnedTenant
                        + "，却被租户 " + tenant + " 选为收单主体：两个方向的配置必须一致");
            }
            routing.put(tenant, Map.of(PaymentChannel.WECHAT, merchant, PaymentChannel.WECHAT_FALLBACK, merchant));
        });
        return new MerchantRouting(routing);
    }

    /**
     * 微信 + 天阙双渠道路由：两套"商户号⇄租户"按各自渠道独立互相印证，同一租户可只在
     * 一个渠道登记（学校 A 走微信商户号、学校 B 走天阙收单是合法形态）。
     *
     * @param wechatMerchantTenants  微信商户号 → 租户（微信回调归属钉扎）
     * @param wechatTenantMerchants  租户 → 微信商户号
     * @param tianqueMerchantTenants 天阙商户号(mno) → 租户（PaaS 回调按 mno 归属）
     * @param tianqueTenantMerchants 租户 → 天阙商户号
     */
    public static MerchantRouting forChannels(Map<String, Long> wechatMerchantTenants,
                                              Map<Long, String> wechatTenantMerchants,
                                              Map<String, Long> tianqueMerchantTenants,
                                              Map<Long, String> tianqueTenantMerchants) {
        MerchantRouting wechat = forWechatFamily(wechatMerchantTenants, wechatTenantMerchants);
        Map<String, Long> pinned = new LinkedHashMap<>();
        tianqueMerchantTenants.forEach((merchant, tenant) -> {
            String key = merchant == null ? "" : merchant.trim();
            if (!key.isEmpty()) {
                pinned.put(key, tenant);
            }
        });
        Map<Long, Map<PaymentChannel, String>> routing = new LinkedHashMap<>(wechat.byTenant);
        tianqueTenantMerchants.forEach((tenant, rawMerchant) -> {
            String merchant = rawMerchant == null ? "" : rawMerchant.trim();
            Long pinnedTenant = pinned.get(merchant);
            if (merchant.isEmpty() || pinnedTenant == null) {
                throw ErrorCode.VALIDATION_FAILED.of("租户 " + tenant + " 选定的天阙商户号 " + merchant
                        + " 没有登记在 feige.v2.payment.tianque.merchant-tenants 里：订单能建但回调无法归属");
            }
            if (!pinnedTenant.equals(tenant)) {
                throw ErrorCode.VALIDATION_FAILED.of("天阙商户号 " + merchant + " 归属租户 " + pinnedTenant
                        + "，却被租户 " + tenant + " 选为收单主体：两个方向的配置必须一致");
            }
            Map<PaymentChannel, String> merged = new LinkedHashMap<>(
                    routing.getOrDefault(tenant, Map.of()));
            merged.put(PaymentChannel.TIANQUE, merchant);
            routing.put(tenant, Map.copyOf(merged));
        });
        return new MerchantRouting(routing);
    }

    /** 未登记任何商户号：资金写路径一律 503，这是未接入渠道的部署的默认形态。 */
    public static MerchantRouting none() {
        return new MerchantRouting(Map.of());
    }

    /**
     * 解析商户号。
     *
     * @throws com.feige.v2.kernel.error.V2Exception {@code CAPABILITY_NOT_CONFIGURED}（503）——
     *                                              该租户没有在这个渠道上登记收单主体
     */
    public String merchantIdOf(long tenantId, PaymentChannel channel) {
        return configuredMerchantId(tenantId, channel)
                .orElseThrow(() -> ErrorCode.CAPABILITY_NOT_CONFIGURED.of("租户 " + tenantId + " 在 " + channel
                        + " 渠道上没有登记收单商户号（feige.v2.payment.wechat.tenant-merchants），拒绝猜测"));
    }

    public java.util.Optional<String> configuredMerchantId(long tenantId, PaymentChannel channel) {
        Objects.requireNonNull(channel, "channel");
        return java.util.Optional.ofNullable(byTenant.getOrDefault(tenantId, Map.of()).get(channel));
    }

    /** 已登记的 "租户/渠道=商户号" 清单：启动日志与自检脚本用，不参与任何资金判定。 */
    public List<String> describe() {
        List<String> lines = new ArrayList<>();
        byTenant.forEach((tenant, perChannel) -> perChannel.forEach(
                (channel, merchant) -> lines.add(tenant + "/" + channel + "=" + merchant)));
        return List.copyOf(lines);
    }
}
