package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ProfileAccess;

/**
 * {@link JooqUserProfilePrivacyAdapter}：账号状态 → 偏好行 → 关注事实的服务端合成，
 * 以及"无偏好行 = 默认可见"的建表语义。
 */
class JooqUserProfilePrivacyAdapterTest {

    private static final Field<String> ACCOUNT_STATUS = field(name("status"), String.class);
    private static final Field<Long> ACCOUNT_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<Long> PRIVACY_TENANT = field(name("tenant_id"), Long.class);
    private static final Field<String> SHOW_HOMEPAGE_TO = field(name("show_homepage_to"), String.class);
    private static final Field<Boolean> SHOW_ONLINE_STATUS = field(name("show_online_status"), Boolean.class);
    private static final Field<String> SHOW_HISTORY_TO = field(name("show_history_to"), String.class);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqUserProfilePrivacyAdapter adapter = new JooqUserProfilePrivacyAdapter(db.dsl());

    private static final long TENANT = 100L;
    private static final long OTHER_TENANT = 200L;

    private ViewerAccess viewer(boolean verified) {
        return new ViewerAccess(PublicId.random(), ActorRole.STUDENT, TENANT,
                verified ? VerificationStatus.VERIFIED : VerificationStatus.UNVERIFIED,
                verified ? TENANT : null, 1L);
    }

    private void enqueueAccount(String status) {
        enqueueAccount(status, TENANT);
    }

    private void enqueueAccount(String status, long tenantId) {
        db.enqueueRows(new Field<?>[] {ACCOUNT_STATUS, ACCOUNT_TENANT}, new Object[] {status, tenantId});
    }

    private void enqueuePrivacy(String homepage, boolean online, String history) {
        db.enqueueRows(new Field<?>[] {PRIVACY_TENANT, SHOW_HOMEPAGE_TO, SHOW_ONLINE_STATUS, SHOW_HISTORY_TO},
                new Object[] {TENANT, homepage, online, history});
    }

    @Test
    @DisplayName("目标账号不存在：RESOURCE_NOT_FOUND 全隐藏（错误码必填）")
    void missingTargetIsHiddenWithNotFound() {
        ProfileAccess access = adapter.accessOf(viewer(true), PublicId.random());
        assertThat(access.profileVisible()).isFalse();
        assertThat(access.denial()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(db.last().normalised()).contains("from `account`");
    }

    @Test
    @DisplayName("封禁账号：ACCOUNT_DISABLED 全隐藏")
    void disabledTargetIsHidden() {
        enqueueAccount("DISABLED");
        ProfileAccess access = adapter.accessOf(viewer(true), PublicId.random());
        assertThat(access.denial()).isEqualTo(ErrorCode.ACCOUNT_DISABLED);
        assertThat(access.followAllowed()).isFalse();
    }

    @Test
    @DisplayName("无偏好行：默认全部可见（V1 建表语义），followAllowed 放行")
    void missingPrivacyRowMeansDefaults() {
        enqueueAccount("ACTIVE");
        ProfileAccess access = adapter.accessOf(viewer(false), PublicId.random());
        assertThat(access.profileVisible()).isTrue();
        assertThat(access.onlineVisible()).isTrue();
        assertThat(access.historyVisible()).isTrue();
        assertThat(access.followAllowed()).isTrue();
        assertThat(access.denial()).isNull();
    }

    @Test
    @DisplayName("跨校硬校验（B2）：外校账号即使无偏好行也全隐藏——不再以读者租户假定同校")
    void crossSchoolAccountIsHiddenEvenWithoutPreferenceRow() {
        // account 行真实租户=200（他校）、无偏好行：旧代码假定同校直接放行（红），B2 后 TENANT_MISMATCH
        enqueueAccount("ACTIVE", OTHER_TENANT);
        ProfileAccess access = adapter.accessOf(viewer(true), PublicId.random());
        assertThat(access.profileVisible()).isFalse();
        assertThat(access.followAllowed()).isFalse();
        assertThat(access.denial()).isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("SAME_SCHOOL 偏好 + 同租户读者：可见且错误码为空")
    void sameSchoolScopeAllowsSameTenantViewer() {
        enqueueAccount("ACTIVE");
        enqueuePrivacy("SAME_SCHOOL", true, "ANYONE");

        ProfileAccess access = adapter.accessOf(viewer(false), PublicId.random());
        assertThat(access.profileVisible()).isTrue();
        assertThat(access.historyVisible()).isTrue();
        assertThat(access.denial()).isNull();
    }

    @Test
    @DisplayName("偏好行属于另一所学校：TENANT_MISMATCH 全隐藏")
    void crossTenantPrivacyRowIsHidden() {
        enqueueAccount("ACTIVE");
        db.enqueueRows(new Field<?>[] {PRIVACY_TENANT, SHOW_HOMEPAGE_TO, SHOW_ONLINE_STATUS, SHOW_HISTORY_TO},
                new Object[] {200L, "ANYONE", true, "ANYONE"});

        ProfileAccess access = adapter.accessOf(viewer(true), PublicId.random());
        assertThat(access.profileVisible()).isFalse();
        assertThat(access.denial()).isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("VERIFIED 范围：未认证读者不可见主页，且错误码带认证语义")
    void verifiedScopeDeniesUnverifiedViewer() {
        enqueueAccount("ACTIVE");
        enqueuePrivacy("VERIFIED", true, "VERIFIED");

        ProfileAccess denied = adapter.accessOf(viewer(false), PublicId.random());
        assertThat(denied.profileVisible()).isFalse();
        assertThat(denied.onlineVisible()).isFalse();
        assertThat(denied.historyVisible()).isFalse();
        assertThat(denied.denial()).isEqualTo(ErrorCode.STUDENT_VERIFICATION_REQUIRED);

        enqueueAccount("ACTIVE");
        enqueuePrivacy("VERIFIED", true, "VERIFIED");
        assertThat(adapter.accessOf(viewer(true), PublicId.random()).profileVisible()).isTrue();
    }

    @Test
    @DisplayName("FOLLOWERS 范围：无关注事实不可见；在线状态受主页可见性收窄")
    void followersScopeRequiresFollowFact() {
        enqueueAccount("ACTIVE");
        enqueuePrivacy("FOLLOWERS", false, "ANYONE");
        db.enqueueExists(false);

        ProfileAccess denied = adapter.accessOf(viewer(true), PublicId.random());
        assertThat(denied.profileVisible()).isFalse();
        assertThat(denied.onlineVisible()).isFalse();
        assertThat(denied.denial()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(db.executed().get(2).normalised()).contains("from `follow_fact`");

        enqueueAccount("ACTIVE");
        enqueuePrivacy("FOLLOWERS", false, "ANYONE");
        db.enqueueExists(true);
        ProfileAccess allowed = adapter.accessOf(viewer(true), PublicId.random());
        assertThat(allowed.profileVisible()).isTrue();
        assertThat(allowed.followAllowed()).isTrue();
    }

    @Test
    @DisplayName("recordVisit：无足迹表是登记过的缺口——只做可见性判定，绝不写库")
    void recordVisitNeverWrites() {
        enqueueAccount("ACTIVE");
        enqueuePrivacy("ANYONE", true, "ANYONE");

        adapter.recordVisit(viewer(true), PublicId.random());

        assertThat(db.statementCount()).as("只有读，没有写").isEqualTo(2);
    }
}
