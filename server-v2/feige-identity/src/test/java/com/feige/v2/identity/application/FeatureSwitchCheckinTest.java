package com.feige.v2.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.feige.v2.identity.port.GrowthRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 签到总开关（forum_setting {@code reward.checkinEnabled}）真实生效核验：
 * 改配置 → signIn 在写签到流水/加积分之前如实拒绝或放行。关闭态 fake 仓储被任何方法触即失败，
 * 证明闸在 repo 访问之前——不是"存了没人读"的假开关。
 */
@DisplayName("reward.checkinEnabled 开关真实控制签到")
class FeatureSwitchCheckinTest {

    private static final PublicId ALICE = PublicId.parse("01991306-7c39-7000-8000-000000000101");

    /** 关闭态用：任何方法被触即视为"闸没拦住"，直接失败。 */
    private static GrowthRepository mustNotBeCalled() {
        return new GrowthRepository() {
            private Object fail() {
                throw new AssertionError("签到关闭时不得访问成长仓储");
            }

            @Override public PointsView findPoints(PublicId accountId) { return (PointsView) fail(); }
            @Override public void applyPointsDelta(PublicId a, long d, String r, String ref) { fail(); }
            @Override public boolean deductPointsIfSufficient(PublicId a, long c, String r, String ref) {
                return (boolean) fail();
            }
            @Override public PointsLogPage listPointsLog(PublicId a, UUID c, int l) { return (PointsLogPage) fail(); }
            @Override public long countPointsLog(PublicId a, List<String> reasons, java.time.Instant f,
                                                 java.time.Instant t) { fail(); return 0L; }
            @Override public long countByRef(PublicId a, String r, String ref) { return (long) fail(); }
            @Override public Optional<SignInRow> latestSignIn(PublicId a) { return (Optional<SignInRow>) fail(); }
            @Override public boolean insertSignIn(PublicId a, LocalDate d, int s, int p) { return (boolean) fail(); }
            @Override public List<SignInRow> recentSignIns(PublicId a, int l) { return (List<SignInRow>) fail(); }
        };
    }

    @Test
    void schoolSignInDenialPrecedesEveryPointsAndSignInFact() {
        GrowthApplicationService service = new GrowthApplicationService(mustNotBeCalled());
        var actor = com.feige.v2.contracts.tenant.ActiveTenant.of(101L, ALICE);
        service.setActionDecisions(request -> {
            org.assertj.core.api.Assertions.assertThat(request.actor()).isEqualTo(actor);
            org.assertj.core.api.Assertions.assertThat(request.action())
                    .isEqualTo(com.feige.v2.contracts.access.BusinessAction.GROWTH_SIGNIN);
            return new com.feige.v2.contracts.access.ActionDecision(request.action().key,
                    com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED, request.action().unverified, 1);
        });
        assertThatThrownBy(() -> service.signIn(actor))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
    }

    @Test
    @DisplayName("0=签到被拒且不触仓储；1=放行到仓储")
    void checkinToggleGuardsSignIn() {
        GrowthApplicationService service = new GrowthApplicationService(mustNotBeCalled());

        // 关闭 → 如实拒绝，且不触仓储
        service.setCheckinEnabled(() -> false);
        assertThatThrownBy(() -> service.signIn(com.feige.v2.contracts.tenant.ActiveTenant.of(101L, ALICE)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);

        // 开启 → 放行到仓储（fake 返回"昨天签过"，连续天数 +1）
        GrowthRepository recording = new GrowthRepository() {
            boolean inserted;
            @Override public PointsView findPoints(PublicId accountId) { return new PointsView(0, LocalDateTime.now()); }
            @Override public void applyPointsDelta(PublicId a, long d, String r, String ref) { }
            @Override public boolean deductPointsIfSufficient(PublicId a, long c, String r, String ref) {
                return false;
            }
            @Override public PointsLogPage listPointsLog(PublicId a, UUID c, int l) {
                return new PointsLogPage(List.of(), null, false);
            }
            @Override public long countPointsLog(PublicId a, List<String> reasons, java.time.Instant f,
                                                 java.time.Instant t) { return 0L; }
            @Override public long countByRef(PublicId a, String r, String ref) { return 0L; }
            @Override public Optional<SignInRow> latestSignIn(PublicId a) {
                return Optional.of(new SignInRow(LocalDate.now().minusDays(1), 1, 1, LocalDateTime.now()));
            }
            @Override public boolean insertSignIn(PublicId a, LocalDate d, int s, int p) { inserted = true; return true; }
            @Override public List<SignInRow> recentSignIns(PublicId a, int l) { return List.of(); }
        };
        GrowthApplicationService open = new GrowthApplicationService(recording);
        open.setCheckinEnabled(() -> true);
        GrowthApplicationService.SignInView view = open.signIn(com.feige.v2.contracts.tenant.ActiveTenant.of(101L, ALICE));
        assertThat(view).isNotNull();
    }
}
