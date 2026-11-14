package com.feige.v2.money.config;

import java.util.Locale;
import java.util.Set;

/**
 * 交易资金模式（{@code feige.v2.trade.funds-mode}）。
 *
 * <p>两种模式解决的是"平台碰不碰交易款"这一个法律定性问题，不是产品开关：
 * <ul>
 *   <li>{@link #MODE_PLATFORM_COLLECT}：平台代收交易款再结算给卖家/骑手。此时平台实际完成
 *       收付款人之间的资金转移，属"从事/变相从事支付业务"，需支付牌照或由持牌机构清分；</li>
 *   <li>{@link #MODE_MATCH_ONLY}（本仓选定）：平台只提供信息撮合，交易款由双方自行结算；
 *       平台只收自己的服务费（自营收入），不再出现"代收后转付"的资金流。</li>
 * </ul>
 *
 * <p>模式切换不删代码、不改表结构：只在"新建代收型支付单"这一处闸口拒绝，历史在途订单
 * 仍可按原路径完成退款/结算（否则切模式会把已收的钱卡死）。
 */
public final class TradeFundsPolicy {

    /** 平台代收交易款（旧模式）。 */
    public static final String MODE_PLATFORM_COLLECT = "PLATFORM_COLLECT";
    /** 纯信息撮合（当前口径）：平台不代收交易款。 */
    public static final String MODE_MATCH_ONLY = "MATCH_ONLY";

    /**
     * 只有"平台自己的商品/服务"可以继续走平台收款。
     *
     * <p>VIP、AI 次数、活动票款、积分兑换属平台自营标的，收的是平台自己的钱；
     * 一旦把这些也关掉，平台就没有任何合法收款场景了，反而更说不清。
     * 钱包充值、二手、跑腿、打赏属"替他人收钱"，在撮合模式下必须拒绝。
     */
    private static final Set<String> PLATFORM_COLLECTION_BIZ_TYPES = Set.of(
            "WALLET_TOP_UP", "SECONDHAND", "ERRAND", "TIP");

    private TradeFundsPolicy() {
    }

    /** 归一化配置值；未知值一律按最严格的一侧处理（撮合），不静默回落到代收。 */
    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return MODE_MATCH_ONLY;
        }
        String value = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        return switch (value) {
            case MODE_PLATFORM_COLLECT, "PLATFORMCOLLECT", "COLLECT" -> MODE_PLATFORM_COLLECT;
            case MODE_MATCH_ONLY, "MATCHONLY", "MATCH" -> MODE_MATCH_ONLY;
            default -> MODE_MATCH_ONLY;
        };
    }

    /**
     * 该业务类型是否被当前模式禁止"平台代收"。
     *
     * <p>{@code bizType} 允许为空：{@code payment_order.biz_type} 在 V23 之前的存量充值单上就是空的，
     * 这里的判据是"这一笔是不是被禁的代收类型"，而不是"调用方必须交代业务主体"——
     * 先抛 {@code NPE} 会让代收模式（即默认的 {@code PLATFORM_COLLECT}）下的老充值单一起 500。
     * 真正的必填校验在 {@code PaymentOrder} 聚合与契约层，不在这里。
     *
     * @param mode    已归一化的模式值
     * @param bizType {@code PaymentBizType} 名称，可为 {@code null}
     */
    public static boolean blocksCollection(String mode, String bizType) {
        if (!MODE_MATCH_ONLY.equals(normalize(mode))) {
            return false;
        }
        if (bizType == null || bizType.isBlank()) {
            return false;
        }
        return PLATFORM_COLLECTION_BIZ_TYPES.contains(bizType.trim().toUpperCase(Locale.ROOT));
    }
}
