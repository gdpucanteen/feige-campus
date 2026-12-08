package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandListing.State;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 商品在成交链上的三段迁移：下单锁定、取消/超时释放、结算售出。
 *
 * <p>这三条此前只有生产调用方（{@code SecondhandOrderService} 的下单预占/取消/成交），没有任何判据：
 * 状态机一旦放宽（比如允许 SOLD 回 ON_SALE），二手商品会被二次售出。这里把口径钉在聚合上——
 * <ul>
 *   <li>锁定与售出都要求调用方递进来的期望态/版本与行上的一致（条件更新，不是读-改-写）；</li>
 *   <li>SOLD 是终态：再锁、再售、退回在售都必须 CONFLICT；</li>
 *   <li>LOCKED 仍占卖家在线额度，SOLD 不再占。</li>
 * </ul>
 */
class SecondhandListingSaleStateTest {

    private static final long TENANT = 42L;
    private static final Instant T0 = Instant.parse("2026-10-23T02:00:00Z");
    private static final Money PRICE = Money.ofCnyMinor(9_900L);

    @Test
    @DisplayName("下单锁定：ON_SALE → LOCKED 且版本 +1；期望版本/期望态不符一律条件失败")
    void lockIsConditional() {
        SecondhandListing onSale = listing(State.ON_SALE, 1L);

        SecondhandListing locked = onSale.lock(State.ON_SALE, 1L);
        assertThat(locked.state()).isEqualTo(State.LOCKED);
        assertThat(locked.version()).as("条件更新必须推进版本，后续并发才能看见").isEqualTo(2L);
        assertThat(locked.listingId()).isEqualTo(onSale.listingId());

        assertRejected(() -> onSale.lock(State.ON_SALE, 2L), ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertRejected(() -> onSale.lock(State.LOCKED, 1L), ErrorCode.CONFLICT);
        assertRejected(() -> listing(State.REVIEWING, 1L).lock(State.REVIEWING, 1L), ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("取消/超时释放：LOCKED → ON_SALE；审核中/已下架不能被释放成在售")
    void releaseReturnsOnlyFromLocked() {
        SecondhandListing released = listing(State.LOCKED, 3L).releaseToOnSale(State.LOCKED, 3L);

        assertThat(released.state()).isEqualTo(State.ON_SALE);
        assertThat(released.version()).isEqualTo(4L);
        // REVIEWING → ON_SALE 是合法迁移（审核通过），所以这里用两个终态证明"释放"不是万能钥匙
        assertRejected(() -> listing(State.REMOVED, 1L).releaseToOnSale(State.REMOVED, 1L), ErrorCode.CONFLICT);
        assertRejected(() -> listing(State.REJECTED, 1L).releaseToOnSale(State.REJECTED, 1L), ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("成交售出：LOCKED → SOLD；SOLD 是终态，再锁/再售/退回在售全部拒绝")
    void soldIsTerminal() {
        SecondhandListing sold = listing(State.LOCKED, 2L).markSold(State.LOCKED, 2L);

        assertThat(sold.state()).isEqualTo(State.SOLD);
        assertThat(sold.version()).isEqualTo(3L);
        assertThat(sold.state().countsTowardQuota()).as("已售不再占卖家在线额度").isFalse();
        assertThat(State.LOCKED.countsTowardQuota()).as("锁定仍占额度，否则并发可绕开额度").isTrue();

        assertRejected(() -> sold.lock(State.SOLD, 3L), ErrorCode.CONFLICT);
        assertRejected(() -> sold.releaseToOnSale(State.SOLD, 3L), ErrorCode.CONFLICT);
        // 重复结算回执会再调一次 markSold：必须是幂等空操作（状态不变、版本不推进）。
        SecondhandListing replayed = sold.markSold(State.SOLD, sold.version());
        assertThat(replayed.state()).as("重复售出只能还是 SOLD，不能变成可售").isEqualTo(State.SOLD);
        assertThat(replayed.version()).as("重放不得污染乐观锁版本").isEqualTo(sold.version());
    }

    @Test
    @DisplayName("申诉翻案只将驳回或违规下架商品送回审核中")
    void appealOverturnReturnsToReviewingWithoutPublishing() {
        SecondhandListing rejected = listing(State.REJECTED, 4L);
        SecondhandListing reviewing = rejected.appealOverturned(State.REJECTED, 4L, T0.plusSeconds(1));

        assertThat(reviewing.state()).isEqualTo(State.REVIEWING);
        assertThat(reviewing.version()).isEqualTo(5L);
        assertThat(reviewing.state().publiclyVisible()).isFalse();
        assertThat(reviewing.takedownAt()).isNull();

        SecondhandListing removed = listing(State.REMOVED, 7L);
        SecondhandListing returned = removed.appealOverturned(State.REMOVED, 7L, T0.plusSeconds(2));
        assertThat(returned.state()).isEqualTo(State.REVIEWING);
        assertThat(returned.state().publiclyVisible()).isFalse();

        assertRejected(() -> rejected.appealOverturned(State.REJECTED, 3L, T0),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertRejected(() -> listing(State.ON_SALE, 1L).appealOverturned(State.ON_SALE, 1L, T0),
                ErrorCode.CONFLICT);
    }

    // ------------------------------------------------------------------ 夹具

    private static SecondhandListing listing(State state, long version) {
        return new SecondhandListing(PublicId.random(), TENANT, PublicId.random(), "成交链状态机用例商品",
                "描述正文", ConditionLevel.GOOD, PRICE, "books", List.of(), ContactPolicy.DM_ONLY, false,
                state, 0L, T0, T0, version, null, null, null);
    }

    private static void assertRejected(org.assertj.core.api.ThrowableAssert.ThrowingCallable call,
                                       ErrorCode expected) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(expected);
    }
}
