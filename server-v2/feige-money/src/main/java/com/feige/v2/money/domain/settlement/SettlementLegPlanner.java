package com.feige.v2.money.domain.settlement;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerSourceType;

/**
 * 把一条跨上下文 {@link SettlementCommand} 翻译成双式记账腿。
 *
 * <p>为什么单独成类：二手放款、骑手收益、VIP、AI 额度、积分兑换、赞赏、提现如果各写一套 SQL
 * 改余额，就会重演 V1"每个业务自己算钱"的问题。这里强制所有结算共用一套规则：
 * <ul>
 *   <li>命令里的 payer = 余额减少方，payee = 余额增加方；</li>
 *   <li>单边命令必须配一个平台侧对手账户（备付金/担保/收入/VIP 负债/额度池），
 *       从而任何结算都满足"有借必有贷、借贷必相等"；</li>
 *   <li>额度类（AI_TOKEN / SCORE）的对手方是同科目的平台池，因此额度结算在同一计量单位内平。</li>
 * </ul>
 */
public final class SettlementLegPlanner {

    public static final SettlementLegPlanner INSTANCE = new SettlementLegPlanner();

    private SettlementLegPlanner() {
    }

    /**
     * 平台侧对手账户。允许部分缺省：只有真正被某类结算用到的账户才必须存在，
     * 缺失时在 {@link #plan} 里报 {@code RESOURCE_NOT_FOUND}，不会因为无关科目未开通而阻塞结算。
     *
     * @param cash    平台备付金（渠道已结算资金，ASSET）
     * @param escrow  平台代持担保资金（LIABILITY）
     * @param revenue 平台已确认收入（REVENUE）
     * @param vip     VIP 未交付负债（LIABILITY）
     * @param pools   额度类科目的平台池：type -> LIABILITY 账户
     */
    public record PlatformAccounts(LedgerAccount cash, LedgerAccount escrow, LedgerAccount revenue,
                                   LedgerAccount vip, Map<LedgerAccountType, LedgerAccount> pools) {

        public PlatformAccounts {
            pools = Map.copyOf(pools == null ? Map.of() : pools);
        }

        public static PlatformAccounts none() {
            return new PlatformAccounts(null, null, null, null, Map.of());
        }

        LedgerAccount requireCash() {
            return require(cash, "平台备付金(USER_WALLET/ASSET)");
        }

        LedgerAccount requireEscrow() {
            return require(escrow, "平台担保资金(PLATFORM_ESCROW)");
        }

        LedgerAccount requireRevenue() {
            return require(revenue, "平台收入(PLATFORM_REVENUE)");
        }

        LedgerAccount requireVip() {
            return require(vip, "VIP 未交付负债(VIP_LIABILITY)");
        }

        LedgerAccount pool(LedgerAccountType type) {
            return require(pools.get(type), type + " 平台额度池");
        }

        private static LedgerAccount require(LedgerAccount account, String label) {
            if (account == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("缺少对手账户: " + label);
            }
            return account;
        }
    }

    /**
     * 默认落在 AVAILABLE 槽位：绝大多数结算花的是用户可用余额。
     *
     * @param accounts 命令涉及的 payer/payee 账户（已由应用层按 id 解析并校验租户）
     */
    public List<LedgerLeg> plan(SettlementCommand command, Map<PublicId, LedgerAccount> accounts,
                               PublicId settlementId, PlatformAccounts platform) {
        return plan(command, accounts, settlementId, platform, LedgerBalanceSlot.AVAILABLE);
    }

    /**
     * @param customerSlot 客户侧账户动用哪个槽位。提现必须先冻结再出款，因此出款腿走 FROZEN，
     *                     而平台对手账户（备付金/担保/池）永远记在 AVAILABLE 上。
     */
    public List<LedgerLeg> plan(SettlementCommand command, Map<PublicId, LedgerAccount> accounts,
                               PublicId settlementId, PlatformAccounts platform, LedgerBalanceSlot customerSlot) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(customerSlot, "customerSlot");
        Money amount = command.amount();
        PublicId sourceId = Objects.requireNonNull(settlementId, "settlementId");
        List<LedgerLeg> legs = new ArrayList<>(2);

        LedgerAccount payer = command.payerAccountId() == null ? null : requireAccount(accounts, command.payerAccountId());
        LedgerAccount payee = command.payeeAccountId() == null ? null : requireAccount(accounts, command.payeeAccountId());
        if (payer == null && payee == null) {
            throw ErrorCode.SETTLEMENT_NOT_ELIGIBLE.of(command.kind() + " 至少需要一个参与账户");
        }
        if (payer != null && payee != null) {
            // 双边命令：资金从 payer 流向 payee，不需要平台对手方。
            requireSameTenant(command.tenantId(), payer, payee);
            decrease(payer, amount, sourceId, customerSlot, legs);
            increase(payee, amount, sourceId, customerSlot, legs);
            return validatePlan(command, legs);
        }
        LedgerAccount side = payer != null ? payer : payee;
        requireSameTenant(command.tenantId(), side);
        if (side.type().isQuotaLedger()) {
            LedgerAccount pool = platform.pool(side.type());
            pool.requireTenant(command.tenantId());
            pool.requireCurrency(amount.currency());
            side.requireCurrency(amount.currency());
            if (payer != null) {
                decrease(payer, amount, sourceId, customerSlot, legs);
                decrease(pool, amount, sourceId, LedgerBalanceSlot.AVAILABLE, legs);
            } else {
                increase(payee, amount, sourceId, customerSlot, legs);
                increase(pool, amount, sourceId, LedgerBalanceSlot.AVAILABLE, legs);
            }
            return validatePlan(command, legs);
        }
        Contra contra = resolveContra(command.kind(), platform);
        // 单边命令的对手方方向由结算类型决定：收款类让平台负债/收入增加，出金类让备付金减少。
        if (payer != null) {
            decrease(payer, amount, sourceId, customerSlot, legs);
            applyContra(contra, amount, sourceId, legs);
        } else {
            increase(payee, amount, sourceId, customerSlot, legs);
            applyContra(contra.opposite(), amount, sourceId, legs);
        }
        return validatePlan(command, legs);
    }

    private static void applyContra(Contra contra, Money amount, PublicId sourceId, List<LedgerLeg> legs) {
        if (contra.increase()) {
            increase(contra.account(), amount, sourceId, LedgerBalanceSlot.AVAILABLE, legs);
        } else {
            decrease(contra.account(), amount, sourceId, LedgerBalanceSlot.AVAILABLE, legs);
        }
    }

    /** 单边结算的平台对手科目与增减方向。 */
    private static Contra resolveContra(SettlementCommand.SettlementKind kind, PlatformAccounts platform) {
        return switch (kind) {
            // 充值：资金从渠道进入平台备付金，同时平台对用户的负债增加。
            case TOP_UP -> new Contra(platform.requireCash(), true);
            // 提现：备付金真实出金。
            case WITHDRAWAL -> new Contra(platform.requireCash(), false);
            // 额度购买：当场确认收入（额度本身的发放由 AI 上下文以同单位结算）。
            case AI_TOKEN_PURCHASE -> new Contra(platform.requireRevenue(), true);
            case VIP_PURCHASE -> new Contra(platform.requireVip(), true);
            case VIP_REFUND -> new Contra(platform.requireVip(), false);
            // 额度购买失败：当场收入冲回（额度侧回补走同科目池，见上面的 quota 分支）。
            // AI_TOKEN_REFUND 由 AI 上下文以 payee-only 形态投递（payer=null，payee=用户钱包），
            // 同 RIDER_EARNING 的翻转约定：声明 increase，payee 分支取 opposite 后即 revenue 出账
            // （DEBIT）。声明为 decrease 时 payee 分支会生成同向 CREDIT，退款必 LEDGER_IMBALANCE
            // （与 VC-157 的 RIDER_EARNING 同族，真库/计划器单测双重实证）。
            case AI_TOKEN_REFUND -> new Contra(platform.requireRevenue(), true);
            // 跑腿与活动资金先挂在担保户，履约完成后再结算出去。
            // RIDER_EARNING 由交易域以 payee-only 形态投递（payer=null，payee=骑手结算账户），
            // payee 分支取 opposite 后即 escrow 出账（DEBIT）；声明为 increase 是约定：
            // 该声明的方向按"payer 侧应用"登记，payee 分支翻转使用。
            // 真库实证（VC-157）：声明为 false 时 payee 分支对 escrow 生成同向 CREDIT，
            // DEBIT 0/CREDIT 双倍收益，骑手收益结算必平不了。
            case RIDER_EARNING -> new Contra(platform.requireEscrow(), true);
            case RIDER_DEBIT -> new Contra(platform.requireEscrow(), true);
            case ACTIVITY_FEE -> new Contra(platform.requireEscrow(), true);
            case ACTIVITY_REFUND -> new Contra(platform.requireEscrow(), false);
            // 二手平台佣金：payer 是担保持有账户（LIABILITY 减少），对手方确认平台收入（REVENUE 增加）。
            case SECONDHAND_PLATFORM_FEE -> new Contra(platform.requireRevenue(), true);
            // 双边类型若只给了一侧，说明命令构造有误，不做猜测；积分兑换必须以积分科目为付款方。
            case ESCROW_RELEASE, ESCROW_REFUND, TIP, SCORE_REDEEM -> throw ErrorCode.SETTLEMENT_NOT_ELIGIBLE
                    .of(kind + " 必须给出对应的双边账户（积分兑换需使用 SCORE 科目账户）");
        };
    }

    private static List<LedgerLeg> validatePlan(SettlementCommand command, List<LedgerLeg> legs) {
        Money debits = legs.stream().filter(leg -> leg.direction() == LedgerDirection.DEBIT)
                .map(LedgerLeg::amount).reduce(Money.ofMinor(0L, command.amount().currency()), Money::add);
        Money credits = legs.stream().filter(leg -> leg.direction() == LedgerDirection.CREDIT)
                .map(LedgerLeg::amount).reduce(Money.ofMinor(0L, command.amount().currency()), Money::add);
        if (!debits.equals(credits) || legs.size() < 2) {
            throw ErrorCode.LEDGER_IMBALANCE.of("结算 " + command.kind() + " 生成的分录不平: DEBIT " + debits
                    + " CREDIT " + credits);
        }
        return legs;
    }

    private static void increase(LedgerAccount account, Money amount, PublicId sourceId, LedgerBalanceSlot slot,
                                 List<LedgerLeg> legs) {
        legs.add(new LedgerLeg(account.accountId(), account.nature().increasesOn(), slot, amount,
                LedgerSourceType.SETTLEMENT, sourceId, null));
    }

    private static void decrease(LedgerAccount account, Money amount, PublicId sourceId, LedgerBalanceSlot slot,
                                 List<LedgerLeg> legs) {
        legs.add(new LedgerLeg(account.accountId(), account.nature().decreasesOn(), slot, amount,
                LedgerSourceType.SETTLEMENT, sourceId, null));
    }

    private static LedgerAccount requireAccount(Map<PublicId, LedgerAccount> accounts, PublicId accountId) {
        LedgerAccount account = accounts.get(accountId);
        if (account == null) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("结算涉及的账本账户不存在: " + accountId);
        }
        return account;
    }

    private static void requireSameTenant(Long tenantId, LedgerAccount... accounts) {
        if (tenantId == null) {
            throw ErrorCode.TENANT_CONTEXT_MISSING.of("结算命令缺少租户上下文");
        }
        for (LedgerAccount account : accounts) {
            account.requireTenant(tenantId);
        }
    }

    private record Contra(LedgerAccount account, boolean increase) {
        Contra opposite() {
            return new Contra(account, !increase);
        }
    }
}
