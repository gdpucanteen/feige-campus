package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.application.SettlementApplicationService;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.port.AuditTrailPort;
import com.feige.v2.money.port.SettlementRepository;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 落账失败之后，"失败"这件事本身必须留下来。
 *
 * <p>{@code MoneyWorld} 的 UnitOfWork 只串行化、不回滚，所以既有内存用例结构性地看不见这个缺陷：
 * 在同一个工作单元里 {@code save(FAILED)} 随后又抛异常，生产上那行会随分录一起回滚掉，而在替身里它
 * 留下来了（{@code MoneyWorld} 自己的注释也写明"真回滚语义仍由真库证"）。本用例因此自带一个会回滚的
 * 仓储与同款深度语义的工作单元，扮演 {@code JooqUnitOfWork} 的行为。
 */
@DisplayName("结算落账失败的可留痕性")
class SettlementFailureDurabilityTest {

    @Test
    @DisplayName("分录失败被回滚后，结算单仍以 FAILED 落地并留审计；同键重试复用同一行")
    void postingFailureStaysDurableAfterRollback() {
        MoneyWorld world = new MoneyWorld();
        PublicId buyer = PublicId.random();
        PublicId seller = PublicId.random();
        PublicId operator = PublicId.random();

        world.userWallet(TENANT, buyer);
        PaymentOrder order = world.escrowOrder(buyer, world.userWallet(TENANT, buyer).accountId(), 1_00);
        world.confirmPaid(order);
        PublicId escrowAccount = world.escrow(TENANT).accountId();
        PublicId sellerWallet = world.userWallet(TENANT, seller).accountId();

        RollbackAwareSettlements store = new RollbackAwareSettlements();
        RecordingAudit audit = new RecordingAudit();
        SettlementApplicationService service = new SettlementApplicationService(store, world.ledger, world.events,
                audit, store, world.time, world.ids);

        // 担保户只有 1 元却要放出 5 元：账本在落任何分录之前就拒绝，正是生产上的余额不足路径。
        SettlementCommand overdraft = world.settlement(SettlementCommand.SettlementKind.ESCROW_RELEASE,
                order.orderId(), escrowAccount, sellerWallet, cny(5_00), "settle-posting-failure");

        assertThatThrownBy(() -> service.settle(overdraft, operator, LedgerBalanceSlot.AVAILABLE))
                .as("落账失败必须原样抛给调用方，不被改写成 500")
                .isInstanceOf(V2Exception.class);

        // 回滚抹掉了事务内的 PENDING 行，失败事实必须由回滚之后的第二个工作单元补上。
        SettlementRecord failed = store.findByBusinessEvent(overdraft.businessEventId()).orElse(null);
        assertThat(failed).as("失败事实不能随分录一起回滚消失").isNotNull();
        assertThat(failed.state()).isEqualTo(SettlementRecord.State.FAILED);
        assertThat(failed.failureReason()).as("留下可复盘的失败原因").isNotBlank();
        assertThat(store.size()).as("同一业务事实只留一行").isEqualTo(1);
        assertThat(audit.actions()).as("失败必须进审计面").contains("SETTLEMENT_POSTING_FAILED");
        assertThat(world.available(sellerWallet)).as("钱没有动过").isEqualTo(cny(0));

        // 同键重试：必须真的命中 FAILED→PENDING 的重试分支（回滚语义下这行原本根本不存在），
        // 失败后仍在同一行上，不新起第二行，但这一次尝试要另留一条审计。
        assertThatThrownBy(() -> service.settle(overdraft, operator, LedgerBalanceSlot.AVAILABLE))
                .isInstanceOf(V2Exception.class);
        assertThat(store.size()).as("重试复用同一行，不新起一行").isEqualTo(1);
        SettlementRecord retried = store.findByBusinessEvent(overdraft.businessEventId()).orElseThrow();
        assertThat(retried.state()).as("已是 FAILED 不再重复迁移状态").isEqualTo(SettlementRecord.State.FAILED);
        assertThat(retried.settlementId()).as("沿用首次签发的结算号").isEqualTo(failed.settlementId());
        assertThat(audit.actions().stream().filter("SETTLEMENT_POSTING_FAILED"::equals).count())
                .as("每一次落账失败都单独留痕，重试再失败不能吞成一条老记录")
                .isEqualTo(2);
        assertThat(world.available(sellerWallet)).as("两次尝试都没动过钱").isEqualTo(cny(0));
    }

    /**
     * 会回滚的结算仓储，本身兼任 {@link UnitOfWork}：进入最外层工作单元时快照，抛异常时整份还原。
     * 深度语义与 {@code JooqUnitOfWork} 一致（嵌套=加入外层，只有最外层负责提交或回滚）。
     */
    private static final class RollbackAwareSettlements implements SettlementRepository, UnitOfWork {

        private final Map<PublicId, SettlementRecord> rows = new LinkedHashMap<>();
        private Map<PublicId, SettlementRecord> snapshot;
        private int depth;

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            boolean outermost = depth == 0;
            if (outermost) {
                snapshot = new LinkedHashMap<>(rows);
            }
            depth++;
            try {
                T result = action.get();
                if (outermost) {
                    snapshot = null;
                }
                return result;
            } catch (RuntimeException ex) {
                if (outermost) {
                    Map<PublicId, SettlementRecord> rolled = snapshot;
                    rows.clear();
                    if (rolled != null) {
                        rows.putAll(rolled);
                    }
                    snapshot = null;
                }
                throw ex;
            } finally {
                depth--;
            }
        }

        @Override
        public synchronized Optional<SettlementRecord> findByBusinessEvent(String businessEventId) {
            return rows.values().stream()
                    .filter(record -> record.businessEventId().equals(businessEventId))
                    .findFirst();
        }

        @Override
        public synchronized Optional<SettlementRecord> findByUniqueKey(long tenantId, PublicId orderId,
                                                                      SettlementCommand.SettlementKind kind,
                                                                      String uniqueSuffix) {
            return rows.values().stream()
                    .filter(record -> record.tenantId() == tenantId && record.orderId().equals(orderId)
                            && record.kind() == kind && record.uniqueSuffix().equals(uniqueSuffix))
                    .findFirst();
        }

        @Override
        public synchronized List<SettlementRecord> findByOrder(PublicId orderId) {
            List<SettlementRecord> matches = new ArrayList<>();
            rows.values().stream().filter(record -> record.orderId().equals(orderId)).forEach(matches::add);
            return matches;
        }

        @Override
        public synchronized Optional<SettlementRecord> findById(PublicId settlementId) {
            return Optional.ofNullable(rows.get(settlementId));
        }

        @Override
        public synchronized SettlementRecord insert(SettlementRecord record) {
            if (findByBusinessEvent(record.businessEventId()).isPresent()) {
                throw new IllegalStateException("唯一键 business_event_id 冲突");
            }
            if (findByUniqueKey(record.tenantId(), record.orderId(), record.kind(), record.uniqueSuffix())
                    .isPresent()) {
                throw new IllegalStateException("唯一键 (tenant_id, order_id, kind, unique_suffix) 冲突");
            }
            rows.put(record.settlementId(), record);
            return record;
        }

        @Override
        public synchronized SettlementRecord save(SettlementRecord record, long expectedVersion) {
            SettlementRecord current = rows.get(record.settlementId());
            if (current == null || current.expectedVersion() != expectedVersion) {
                throw new IllegalStateException("version CAS 失败");
            }
            rows.put(record.settlementId(), record);
            return record;
        }

        @Override
        public synchronized CursorPage<SettlementRecord> findWithdrawalsByPayerAccount(long tenantId,
                PublicId payerAccountId, String cursor, int pageSize, Set<SettlementRecord.State> states) {
            throw new UnsupportedOperationException("本用例不翻提现列表");
        }

        @Override
        public synchronized CursorPage<SettlementRecord> findWithdrawalsByTenant(long tenantId, String cursor,
                int pageSize, Set<SettlementRecord.State> states) {
            throw new UnsupportedOperationException("本用例不翻管理端提现队列");
        }

        synchronized int size() {
            return rows.size();
        }
    }

    /** 记下动作名的审计替身：失败路径的审计必须在回滚之后再写，否则会跟着一起消失。 */
    private static final class RecordingAudit implements AuditTrailPort {

        private final List<String> recorded = new ArrayList<>();

        @Override
        public synchronized void record(AuditFact fact) {
            recorded.add(fact.action());
        }

        synchronized List<String> actions() {
            return recorded;
        }
    }
}
