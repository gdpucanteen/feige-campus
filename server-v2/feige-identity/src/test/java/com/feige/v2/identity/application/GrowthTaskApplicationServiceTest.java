package com.feige.v2.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.feige.v2.identity.domain.TaskClaim;
import com.feige.v2.identity.port.GrowthRepository;
import com.feige.v2.identity.port.GrowthTaskRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("每日任务：进度取当日流水、按天幂等领取、奖励加分（V134）")
class GrowthTaskApplicationServiceTest {

    private static final Instant T0 = Instant.parse("2026-10-31T04:00:00Z");
    private static final PublicId ACCOUNT = PublicId.random();

    private FakeTasks claims;
    private FakeGrowth growthRows;
    private GrowthTaskApplicationService service;

    @BeforeEach
    void setUp() {
        claims = new FakeTasks();
        growthRows = new FakeGrowth();
        service = new GrowthTaskApplicationService(claims, new GrowthApplicationService(growthRows),
                UnitOfWork.passthrough(), TimeProvider.fixed(T0));
    }

    @Test
    @DisplayName("今日任务：六个任务齐发，进度按来源 reason 汇总（TRADE 认二手+跑腿），领取状态按当日行")
    void todayAggregatesProgressAndClaims() {
        growthRows.counts.put("POST", 2L);
        growthRows.counts.put("SECONDHAND_DEAL", 1L);
        growthRows.counts.put("ERRAND_COMPLETE", 1L);
        String day = service.today(ACCOUNT).date();
        TaskClaim claimed = new TaskClaim(PublicId.random(), ACCOUNT, "POST", LocalDate.parse(day), 5, T0);
        claims.rows.put(claimed.id(), claimed);

        GrowthTaskApplicationService.TodayTasksView view = service.today(ACCOUNT);

        assertThat(view.tasks()).hasSize(GrowthTask.values().length);
        GrowthTaskApplicationService.TaskProgressView post = view.tasks().stream()
                .filter(t -> t.code().equals("POST")).findFirst().orElseThrow();
        assertThat(post.progress()).isEqualTo(2);
        assertThat(post.completed()).isTrue();
        assertThat(post.claimed()).isTrue();
        GrowthTaskApplicationService.TaskProgressView trade = view.tasks().stream()
                .filter(t -> t.code().equals("TRADE")).findFirst().orElseThrow();
        assertThat(trade.progress()).as("二手成交+跑腿完成都算成交任务").isEqualTo(2);
        GrowthTaskApplicationService.TaskProgressView comment = view.tasks().stream()
                .filter(t -> t.code().equals("COMMENT")).findFirst().orElseThrow();
        assertThat(comment.completed()).isFalse();
        assertThat(comment.claimed()).isFalse();
    }

    @Test
    void deniedIncentiveCannotClaimTaskPoints() {
        var growth = new GrowthApplicationService(growthRows);
        var tasks = new GrowthTaskApplicationService(claims, growth, UnitOfWork.passthrough(), TimeProvider.fixed(T0));
        var actor = com.feige.v2.contracts.tenant.ActiveTenant.of(101L, ACCOUNT);
        growth.setActionDecisions(request -> {
            assertThat(request.actor()).isEqualTo(actor);
            assertThat(request.action()).isEqualTo(com.feige.v2.contracts.access.BusinessAction.GROWTH_INCENTIVE_JOIN);
            return new com.feige.v2.contracts.access.ActionDecision(request.action().key,
                    com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED, request.action().verified, 5);
        });
        growthRows.counts.put("POST", 1L);
        assertThatThrownBy(() -> tasks.claim(actor, "POST")).isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        assertThat(claims.rows).isEmpty();
        assertThat(growthRows.awards).isEmpty();
    }

    @Test
    @DisplayName("领取：完成才可领，奖励写入积分流水（TASK_REWARD），重复领取幂等不再加分")
    void claimAwardsOnce() {
        growthRows.counts.put("POST", 1L);

        GrowthTaskApplicationService.ClaimResultView first = service.claim(com.feige.v2.contracts.tenant.ActiveTenant.of(101L, ACCOUNT), "post");

        assertThat(first.code()).isEqualTo("POST");
        assertThat(first.rewardPoints()).isEqualTo(5);
        assertThat(first.alreadyClaimed()).isFalse();
        assertThat(growthRows.awards).hasSize(1);
        assertThat(growthRows.awards.get(0)).containsExactly("TASK_REWARD", "5", ACCOUNT.value());
        assertThat(claims.rows).hasSize(1);

        GrowthTaskApplicationService.ClaimResultView replay = service.claim(com.feige.v2.contracts.tenant.ActiveTenant.of(101L, ACCOUNT), "POST");
        assertThat(replay.alreadyClaimed()).isTrue();
        assertThat(replay.rewardPoints()).isEqualTo(5);
        assertThat(growthRows.awards).as("重放不得二次加分").hasSize(1);
    }

    @Test
    @DisplayName("未完成 409 并点名进度；未知任务码 404")
    void rejectsIncompleteAndUnknown() {
        assertThatThrownBy(() -> service.claim(com.feige.v2.contracts.tenant.ActiveTenant.of(101L, ACCOUNT), "COMMENT"))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.CONFLICT))
                .hasMessageContaining("尚未完成");
        assertThatThrownBy(() -> service.claim(com.feige.v2.contracts.tenant.ActiveTenant.of(101L, ACCOUNT), "NOT_A_TASK"))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThat(growthRows.awards).isEmpty();
    }

    @Test
    @DisplayName("任务定义：码唯一、目标为正、奖励为正、解析大小写不敏感")
    void taskDefinitionsAreSane() {
        assertThat(java.util.Arrays.stream(GrowthTask.values()).map(GrowthTask::code).distinct().count())
                .isEqualTo(GrowthTask.values().length);
        for (GrowthTask task : GrowthTask.values()) {
            assertThat(task.target()).isPositive();
            assertThat(task.rewardPoints()).isPositive();
            assertThat(task.sources()).isNotEmpty();
        }
        assertThat(GrowthTask.parse("sign_in")).contains(GrowthTask.SIGN_IN);
        assertThat(GrowthTask.parse("nope")).isEmpty();
    }

    // ------------------------------------------------------------------ 台架

    static final class FakeTasks implements GrowthTaskRepository {

        final Map<PublicId, TaskClaim> rows = new LinkedHashMap<>();

        @Override
        public List<TaskClaim> claimsOn(PublicId accountId, LocalDate claimDate) {
            return rows.values().stream()
                    .filter(row -> row.accountId().equals(accountId) && row.claimDate().equals(claimDate))
                    .toList();
        }

        @Override
        public Optional<TaskClaim> findClaim(PublicId accountId, String taskCode, LocalDate claimDate) {
            return rows.values().stream()
                    .filter(row -> row.accountId().equals(accountId) && row.taskCode().equals(taskCode)
                            && row.claimDate().equals(claimDate))
                    .findFirst();
        }

        @Override
        public boolean insert(TaskClaim claim) {
            boolean duplicate = rows.values().stream().anyMatch(row -> row.accountId().equals(claim.accountId())
                    && row.taskCode().equals(claim.taskCode()) && row.claimDate().equals(claim.claimDate()));
            if (duplicate) {
                return false;
            }
            rows.put(claim.id(), claim);
            return true;
        }
    }

    static final class FakeGrowth implements GrowthRepository {

        final Map<String, Long> counts = new LinkedHashMap<>();
        final List<String[]> awards = new ArrayList<>();

        @Override
        public PointsView findPoints(PublicId accountId) {
            return new PointsView(0L, LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC));
        }

        @Override
        public void applyPointsDelta(PublicId accountId, long delta, String reason, String refType) {
            awards.add(new String[]{reason, String.valueOf(delta), accountId.value()});
        }

        /** 与生产同语义：余额足够才扣并记流水，余额不足返回 false 且不记。 */
        long balance;

        @Override
        public boolean deductPointsIfSufficient(PublicId accountId, long cost, String reason, String refType) {
            if (cost <= 0 || balance < cost) {
                return false;
            }
            balance -= cost;
            awards.add(new String[]{reason, String.valueOf(-cost), accountId.value()});
            return true;
        }

        @Override
        public PointsLogPage listPointsLog(PublicId accountId, UUID cursor, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long countPointsLog(PublicId accountId, List<String> reasons,
                                   java.time.Instant fromInclusive, java.time.Instant toExclusive) {
            return reasons.stream().mapToLong(reason -> counts.getOrDefault(reason, 0L)).sum();
        }

        @Override
        public long countByRef(PublicId accountId, String reason, String refType) {
            return 0L;
        }

        public Optional<SignInRow> latestSignIn(PublicId accountId) {
            return Optional.empty();
        }

        @Override
        public boolean insertSignIn(PublicId accountId, LocalDate signDate, int streakDays, int pointsEarned) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<SignInRow> recentSignIns(PublicId accountId, int limit) {
            return List.of();
        }
    }
}
