package com.feige.v2.identity.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.feige.v2.identity.application.GrowthApplicationService.PointReason;
import com.feige.v2.identity.port.GrowthRepository;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * GR-02 积分防刷三件：UGC 动作日封顶（达到上限静默不发，事实照常）、非业务事件不设封顶、
 * 对冲回收（负向流水 + 幂等 + 未得分不扣）。
 *
 * <p>删除路径（content/social）的接线由各模块测试覆盖；这里钉的是
 * {@link GrowthApplicationService} 本身的裁决口径。
 */
@DisplayName("GR-02 积分防刷：UGC 日封顶 + 对冲回收")
class GrowthPointsAntiAbuseTest {

    /** 行记录 fake：applyPointsDelta 追加、countByRef/countPointsLog 按真实行过滤。 */
    static final class RowsFake implements GrowthRepository {
        record LogRow(PublicId accountId, int delta, String reason, String refType, Instant createdAt) {
        }

        final List<LogRow> rows = new ArrayList<>();

        @Override
        public void applyPointsDelta(PublicId accountId, long delta, String reason, String refType) {
            rows.add(new LogRow(accountId, (int) delta, reason, refType, Instant.now()));
        }

        @Override
        public boolean deductPointsIfSufficient(PublicId accountId, long cost, String reason, String refType) {
            return false;
        }

        @Override
        public PointsLogPage listPointsLog(PublicId accountId, UUID cursor, int limit) {
            return new PointsLogPage(List.of(), null, false);
        }

        @Override
        public long countPointsLog(PublicId accountId, List<String> reasons,
                                   Instant fromInclusive, Instant toExclusive) {
            return rows.stream()
                    .filter(r -> r.accountId().equals(accountId) && reasons.contains(r.reason()))
                    .filter(r -> r.createdAt() != null && !r.createdAt().isBefore(fromInclusive)
                            && r.createdAt().isBefore(toExclusive))
                    .count();
        }

        @Override
        public long countByRef(PublicId accountId, String reason, String refType) {
            return rows.stream()
                    .filter(r -> r.accountId().equals(accountId)
                            && r.reason().equals(reason) && r.refType().equals(refType))
                    .count();
        }

        @Override
        public Optional<SignInRow> latestSignIn(PublicId accountId) {
            return Optional.empty();
        }

        @Override
        public boolean insertSignIn(PublicId accountId, java.time.LocalDate d, int s, int p) {
            return false;
        }

        @Override
        public List<SignInRow> recentSignIns(PublicId accountId, int limit) {
            return List.of();
        }

        @Override
        public PointsView findPoints(PublicId accountId) {
            long total = rows.stream().filter(r -> r.accountId().equals(accountId))
                    .mapToLong(RowsFake.LogRow::delta).sum();
            return new PointsView(total, java.time.LocalDateTime.now());
        }
    }

    private RowsFake growth;
    private GrowthApplicationService service;
    private PublicId alice;
    private final List<String> refs = new ArrayList<>();

    @BeforeEach
    void setUp() {
        growth = new RowsFake();
        service = new GrowthApplicationService(growth);
        alice = PublicId.random();
    }

    private String nextRef(String prefix) {
        String ref = prefix + ":" + PublicId.random().value();
        refs.add(ref);
        return ref;
    }

    private long rowsOf(PointReason reason) {
        return growth.rows.stream().filter(r -> r.reason().equals(reason.name())).count();
    }

    @Test
    @DisplayName("发帖日封顶 5：第 6 篇静默不发（不抛错、不落正分行），事实照常由调用方成立")
    void postDailyCapSilentlyStops() {
        for (int i = 0; i < 5; i++) {
            service.awardPoints(alice, PointReason.POST, nextRef("content"));
        }
        assertThat(rowsOf(PointReason.POST)).isEqualTo(5);

        service.awardPoints(alice, PointReason.POST, nextRef("content"));
        assertThat(rowsOf(PointReason.POST)).as("第 6 篇达到日封顶，静默跳过").isEqualTo(5);
    }

    @Test
    @DisplayName("封顶热读（forum_setting growth.*）：注入供应商即生效，0=当日不发分")
    void dailyCapIsHotReadable() {
        service.setUgcPostDailyCap(() -> 0);
        service.awardPoints(alice, PointReason.POST, nextRef("content"));
        assertThat(rowsOf(PointReason.POST)).isZero();

        service.setUgcPostDailyCap(() -> 1);
        service.awardPoints(alice, PointReason.POST, nextRef("content"));
        assertThat(rowsOf(PointReason.POST)).isEqualTo(1);
        // 达上限静默不发（事实照常成立，无正分行）
        service.awardPoints(alice, PointReason.POST, nextRef("content"));
        assertThat(rowsOf(PointReason.POST)).isEqualTo(1);
    }

    @Test
    @DisplayName("评论日封顶 10：正常用户达不到，刷分单日净收益被钉死")
    void commentDailyCapSilentlyStops() {
        for (int i = 0; i < 10; i++) {
            service.awardPoints(alice, PointReason.COMMENT, nextRef("comment"));
        }
        service.awardPoints(alice, PointReason.COMMENT, nextRef("comment"));
        assertThat(rowsOf(PointReason.COMMENT)).isEqualTo(10);
    }

    @Test
    @DisplayName("非业务事件不设封顶：跑腿完成 30 笔全发（低频高价值事实）")
    void errandCompletionIsNeverCapped() {
        for (int i = 0; i < 30; i++) {
            service.awardPoints(alice, PointReason.ERRAND_COMPLETE, nextRef("errand"));
        }
        assertThat(rowsOf(PointReason.ERRAND_COMPLETE)).isEqualTo(30);
    }

    @Test
    @DisplayName("对冲回收：原 POST 行扣回 -5，OFFSET 行幂等（重复回收不二次扣）")
    void revokeOffsetsOnceAndIdempotent() {
        String ref = nextRef("content");
        service.awardPoints(alice, PointReason.POST, ref);
        assertThat(growth.rows.stream().filter(r -> r.refType().equals(ref)).mapToInt(RowsFake.LogRow::delta).sum())
                .isEqualTo(5);

        service.revokeAwardedPoints(alice, PointReason.POST, ref);
        assertThat(growth.rows.stream().filter(r -> r.refType().equals(ref)).mapToInt(RowsFake.LogRow::delta).sum())
                .as("对冲后净额归零").isEqualTo(0);
        assertThat(rowsOf(PointReason.POST_OFFSET)).isEqualTo(1);

        service.revokeAwardedPoints(alice, PointReason.POST, ref);
        assertThat(rowsOf(PointReason.POST_OFFSET)).as("重复回收幂等").isEqualTo(1);
    }

    @Test
    @DisplayName("未得分的删除不回收（当时已触日封顶）：OFFSET 行不落，余额不为负")
    void revokeSkipsWhenNeverAwarded() {
        // 刷满 POST 日封顶：后续"发帖"均未得分
        for (int i = 0; i < 5; i++) {
            service.awardPoints(alice, PointReason.POST, nextRef("content"));
        }
        String cappedRef = nextRef("content");
        service.awardPoints(alice, PointReason.POST, cappedRef); // 静默跳过，未落行

        service.revokeAwardedPoints(alice, PointReason.POST, cappedRef);

        assertThat(rowsOf(PointReason.POST_OFFSET)).as("未得分不得扣").isZero();
        assertThat(growth.findPoints(alice).totalPoints()).as("余额不得为负").isEqualTo(25);
    }

    @Test
    @DisplayName("日封顶按账号隔离：A 刷满不影响 B 的首篇发分")
    void capsArePerAccount() {
        PublicId bob = PublicId.random();
        for (int i = 0; i < 5; i++) {
            service.awardPoints(alice, PointReason.POST, nextRef("content"));
        }
        service.awardPoints(bob, PointReason.POST, nextRef("content"));
        assertThat(growth.countByRef(bob, "POST",
                refs.get(refs.size() - 1))).isEqualTo(1);
    }
}
