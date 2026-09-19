package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.ProfilePrivacyApplicationService;
import com.feige.v2.social.application.ProfilePrivacyApplicationService.Patch;
import com.feige.v2.social.domain.ProfilePrivacySettings;
import com.feige.v2.social.domain.ProfilePrivacySettings.DirectMessagePolicy;
import com.feige.v2.social.port.ProfilePrivacySettingsPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 个人隐私设置用例的合并语义：默认值只有一份、部分提交不丢未提交字段、写入永远是全量 upsert。
 *
 * <p>这里最贵的失败不是"报错不对"，而是<b>静默丢设置</b>：用户只想关掉"公开我的收藏"，
 * 实现若把另五项按默认值一起写回去，他的"仅关注者私信"就悄悄变成"所有人可私信"。
 * 因此每个用例都断言<b>交给端口的完整对象</b>，而不只是返回值。
 *
 * <p>另外两条断言对应两个真实存在过的错误形状：读写都必须带当前租户（V19 的主键是
 * {@code account_id + tenant_id}，少带一个条件就是把另一所学校的设置当自己的），
 * 以及版本必须随读值传到写入（全量 upsert 少了版本，两个并发 PUT 就互相覆盖对方没碰过的字段）。
 *
 * <p>端口替身是内存实现；真库行为（CAS 零行受影响、插入撞主键）由
 * {@code ProfilePrivacyReadPathsIT} 在 MySQL 上验。
 */
@DisplayName("隐私设置用例：默认值、合并、租户收窄与全量写入")
class ProfilePrivacySettingsMergeTest {

    private static final PublicId ACCOUNT = PublicId.random();
    private static final long TENANT = 4100L;
    private static final Instant STAMPED = Instant.parse("2026-03-01T08:30:00Z");

    @Test
    @DisplayName("无设置行时给领域默认值，且收藏清单默认不公开")
    void missingRowFallsBackToDomainDefaults() {
        FakePort port = new FakePort();
        ProfilePrivacySettings current = service(port).current(TENANT, ACCOUNT);

        assertThat(current.showFavoritesList())
                .as("收藏行为本身是隐私，默认公开等于把受闸门内容的收藏清单泄给读者之外的人")
                .isFalse();
        assertThat(current.directMessagePolicy()).isEqualTo(DirectMessagePolicy.EVERYONE);
        assertThat(current.showFollowingList()).isTrue();
        assertThat(current.showWalletEntry()).isTrue();
        assertThat(current.allowSearchIndexing()).isTrue();
        assertThat(current.showCampusBadge()).isTrue();
        assertThat(current.updatedAt()).as("未落库的默认值没有落库时间，不猜一个").isNull();
        assertThat(current.version()).as("未落库的默认值没有版本号——首建走插入而不是 CAS 更新").isNull();
        assertThat(port.saveCount()).as("读取路径不得顺手写一行").isZero();
        assertThat(port.findTenantId()).as("读设置必须按当前租户收窄").isEqualTo(TENANT);
    }

    @Test
    @DisplayName("只提交一项时，未提交字段按现值写回：全量 upsert 不得把另五项压回默认")
    void singleFieldUpdatePreservesEverythingElse() {
        FakePort port = new FakePort();
        port.row = stored(DirectMessagePolicy.FOLLOWERS_ONLY, false, false, false, false, false);
        ProfilePrivacyApplicationService service = service(port);

        ProfilePrivacySettings saved = service.update(TENANT, ACCOUNT,
                new Patch(null, null, Boolean.TRUE, null, null, null));

        assertThat(port.saved())
                .isEqualTo(stored(DirectMessagePolicy.FOLLOWERS_ONLY, false, true, false, false, false));
        assertThat(saved).isEqualTo(port.saved());
        assertThat(port.saveCount()).isEqualTo(1);
        assertThat(port.savedTenantId()).as("写入落在当前租户的行上，不是账号的全局一行").isEqualTo(TENANT);
    }

    @Test
    @DisplayName("首次提交（此前无设置行）在未提交项上沿用默认值，且不带版本号（首建语义）")
    void firstWriteStartsFromDefaults() {
        FakePort port = new FakePort();
        ProfilePrivacySettings saved = service(port).update(TENANT, ACCOUNT,
                new Patch(DirectMessagePolicy.NONE, null, null, null, null, null));

        assertThat(saved.directMessagePolicy()).isEqualTo(DirectMessagePolicy.NONE);
        assertThat(saved.showFollowingList()).isTrue();
        assertThat(saved.showFavoritesList()).isFalse();
        assertThat(port.saved()).isEqualTo(saved);
        assertThat(saved.updatedAt()).as("应用层不读时钟：落库时间只能由存储侧盖章").isNull();
        assertThat(saved.version()).as("无行时的合并基准没有版本，端口据此走插入分支").isNull();
    }

    @Test
    @DisplayName("多项同时提交一次写入：一次 PUT 只产生一次全量 upsert，版本随读值交给端口")
    void multipleFieldsMergeIntoOneUpsert() {
        FakePort port = new FakePort();
        port.row = stored(DirectMessagePolicy.VERIFIED_ONLY, true, false, true, true, true);

        service(port).update(TENANT, ACCOUNT,
                new Patch(DirectMessagePolicy.NONE, Boolean.FALSE, null, null, Boolean.FALSE, null));

        assertThat(port.saveCount()).as("逐字段写会让\"改一项\"和\"改六项\"走两条写路径").isEqualTo(1);
        assertThat(port.saved()).isEqualTo(stored(DirectMessagePolicy.NONE, false, false, true, false, true));
        assertThat(port.saved().version()).as("CAS 的期望版本必须是刚读到的那一版，否则全量覆盖无从判冲突")
                .isEqualTo(7L);
    }

    @Test
    @DisplayName("空提交被拒且零写入：不产生\"值没变但时间戳前进了\"的假更新")
    void emptyPatchIsRejectedWithoutWrite() {
        FakePort port = new FakePort();
        port.row = ProfilePrivacySettings.defaults();

        assertThatThrownBy(() -> service(port).update(TENANT, ACCOUNT,
                new Patch(null, null, null, null, null, null)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(port.saveCount()).isZero();
    }

    private static ProfilePrivacyApplicationService service(FakePort port) {
        // FollowRepository 只服务于"仅关注者可用"的准入判定，与合并语义无关，给一份空的。
        return new ProfilePrivacyApplicationService(port, new SocialFixtures.InMemoryFollowRepository());
    }

    /** 现值一律带落库时间与版本号（版本 7 是随手取的"已经改过几轮"的样子）。 */
    private static ProfilePrivacySettings stored(DirectMessagePolicy policy, boolean following, boolean favorites,
                                                 boolean wallet, boolean search, boolean badge) {
        return new ProfilePrivacySettings(policy, following, favorites, wallet, search, badge, STAMPED, 7L);
    }

    /** 记录"最后一次交给端口的完整设置 + 写入次数 + 两侧的租户"，合并语义的真相都在这几个观察点上。 */
    private static final class FakePort implements ProfilePrivacySettingsPort {

        private ProfilePrivacySettings row;
        private ProfilePrivacySettings lastSaved;
        private int saveCount;
        private long lastFindTenant;
        private long lastSaveTenant;

        @Override
        public Optional<ProfilePrivacySettings> find(long tenantId, PublicId accountId) {
            this.lastFindTenant = tenantId;
            return Optional.ofNullable(row);
        }

        @Override
        public ProfilePrivacySettings save(long tenantId, PublicId accountId, ProfilePrivacySettings settings) {
            this.lastSaveTenant = tenantId;
            this.lastSaved = settings;
            this.saveCount++;
            this.row = settings;
            return settings;
        }

        ProfilePrivacySettings saved() {
            return lastSaved;
        }

        int saveCount() {
            return saveCount;
        }

        long findTenantId() {
            return lastFindTenant;
        }

        long savedTenantId() {
            return lastSaveTenant;
        }
    }
}
