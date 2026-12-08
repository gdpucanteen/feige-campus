package com.feige.v2.social.application;

import java.util.Objects;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.ProfilePrivacySettings;
import com.feige.v2.social.domain.ProfilePrivacySettings.DirectMessagePolicy;
import com.feige.v2.social.port.FollowRepository;
import com.feige.v2.social.port.ProfilePrivacySettingsPort;

/**
 * 个人隐私设置用例（契约 {@code GET/PUT /api/v2/profile-privacy} 的用例层，
 * 同时是私信准入的判定点）。
 *
 * <p>本类承担四件端口与领域都做不了的事：
 * <ol>
 *   <li><b>默认值出口</b>：{@link ProfilePrivacySettingsPort#find} 在无设置行时返回 empty，
 *       默认值由这里统一给出（{@link ProfilePrivacySettings#defaults()}）——端口注释已写明
 *       "两处默认会漂移"。收藏清单默认<b>不公开</b>是这里唯一不能"看起来更宽松"的默认值：
 *       收藏行为本身是隐私，默认公开等于把"谁收藏了受闸门内容"的清单交给读者之外的人；</li>
 *   <li><b>部分提交的合并</b>：契约 PUT 是 {@code minProperties: 1} 的部分更新，而
 *       {@link ProfilePrivacySettingsPort#save} 是<b>全量</b> upsert。所以顺序被锁死为
 *       读现值 → 用提交子集覆盖对应字段 → 一次全量写入。绝不逐字段 UPDATE：那会让
 *       "只改一项"与"改六项"走两条写路径，任何一条漏写都是静默丢设置；</li>
 *   <li><b>空提交的拦截</b>：空子集合并后就是"值没变但行被重写一次"——{@code updatedAt}
 *       与 {@code version} 都会前进，用户看到"设置刚刚更新"而什么都没改。交付层按契约已经先拒一次
 *       （{@code minProperties}），这里是给直接调用者（管理端批量导入、将来的同步任务）留的下限。</li>
 *   <li><b>私信准入的判定</b>（{@link #requireDirectMessageAllowed}）：设置若只有读写、没有执行点，
 *       "不接受任何私信"就是一个可以在抓包里随意改的展示文案。判定放在这里而不是会话服务里，
 *       是因为"读收件人设置 + 结合读者认证态/关注关系"这件事只有设置的所有者知道该怎么合成。</li>
 * </ol>
 *
 * <p>{@code updatedAt} 一律原样带着现值往下走，由存储侧盖章（端口契约）：应用层不读时钟，
 * 否则"保存成功"的时间戳就成了又一个可被时钟漂移影响的真源。{@code version} 同理随读值走，
 * 全量覆盖时由存储侧做 CAS。
 */
public final class ProfilePrivacyApplicationService {

    private final ProfilePrivacySettingsPort settings;
    private final FollowRepository follows;

    public ProfilePrivacyApplicationService(ProfilePrivacySettingsPort settings, FollowRepository follows) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.follows = Objects.requireNonNull(follows, "follows");
    }

    /**
     * 读取本人设置。无设置行 = 未配置 = 领域默认值（含"收藏清单默认不公开"），
     * 而不是 {@code RESOURCE_NOT_FOUND}：隐私页必须能为新用户渲染。
     *
     * <p>返回的 {@code updatedAt} 为 null 时交付层按 {@code non_null} 省略该字段——
     * 契约里它不是必填，"没落过库"和"某个时间落过错"是两回事。
     */
    public ProfilePrivacySettings current(long tenantId, PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        return settings.find(tenantId, accountId).orElseGet(ProfilePrivacySettings::defaults);
    }

    /**
     * 合并提交子集后全量保存，返回落库后的设置（{@code updatedAt} 由存储侧盖章）。
     *
     * @param patch 提交子集；{@code null} 分量表示"这项不改"
     */
    public ProfilePrivacySettings update(long tenantId, PublicId accountId, Patch patch) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(patch, "patch");
        if (!patch.carriesAnySetting()) {
            throw ErrorCode.VALIDATION_FAILED.of("隐私设置更新至少要提交一项，空提交不产生写入");
        }
        return settings.save(tenantId, accountId, patch.applyTo(current(tenantId, accountId)));
    }

    /**
     * 收件人的私信准入策略是否放行这位读者。<b>由会话创建的必经路径调用</b>
     * （{@code DirectMessageApplicationService#open}，{@code send} 与 {@code openView} 都经过它），
     * 因此不存在"绕开建会话接口就能发私信"的旁路。
     *
     * <p>判定用的是<b>收件人当前租户</b>下的设置，而不是读者视角：同一账号在 A 校收不到私信、
     * 在 B 校能收到，是两校各自的选择。缺设置行按默认值 {@code EVERYONE} 放行——
     * "没配过隐私的存量用户突然收不到私信"会让一次上线变成事故，而这一项的默认值本来就是不收紧。
     *
     * <p>拒绝统一用 {@code ACCESS_DENIED}：不给"这人不收私信"和"这人不在线"两种不同的可探测差异。
     */
    public void requireDirectMessageAllowed(ViewerAccess reader, long tenantId, PublicId recipientId) {
        if (!directMessageAllowed(reader, tenantId, recipientId)) {
            throw ErrorCode.ACCESS_DENIED.of("对方设置了私信准入范围，当前账号不在范围内");
        }
    }

    boolean directMessageAllowed(ViewerAccess reader, long tenantId, PublicId recipientId) {
        Objects.requireNonNull(reader, "reader");
        Objects.requireNonNull(recipientId, "recipientId");
        DirectMessagePolicy policy = settings.find(tenantId, recipientId)
                .map(ProfilePrivacySettings::directMessagePolicy)
                .orElseGet(() -> ProfilePrivacySettings.defaults().directMessagePolicy());
        return switch (policy) {
            case EVERYONE -> true;
            // 认证态取读者令牌里的快照（同一租户下的在校认证），不看客户端有没有传学校。
            case VERIFIED_ONLY -> reader.verified();
            case FOLLOWERS_ONLY -> follows.findActive(reader.actorId(), recipientId).isPresent();
            case NONE -> false;
        };
    }

    /**
     * 隐私设置的部分提交子集：与契约 {@code ProfilePrivacyUpdateRequest} 同形状（全部分量可空），
     * 但它是用例入参而不是线上报文——交付层负责绑定 JSON 与 {@code minProperties}，
     * 合并规则只有这一份真源。
     */
    public record Patch(DirectMessagePolicy directMessagePolicy, Boolean showFollowingList,
                        Boolean showFavoritesList, Boolean showWalletEntry, Boolean allowSearchIndexing,
                        Boolean showCampusBadge) {

        /** 是否至少提交了一项（契约 {@code minProperties: 1} 的领域侧表达）。 */
        public boolean carriesAnySetting() {
            return directMessagePolicy != null || showFollowingList != null || showFavoritesList != null
                    || showWalletEntry != null || allowSearchIndexing != null || showCampusBadge != null;
        }

        /** 未提交的字段一律沿用现值：一次 PUT 不得把用户没碰过的开关静默改回默认。 */
        public ProfilePrivacySettings applyTo(ProfilePrivacySettings current) {
            Objects.requireNonNull(current, "current");
            return new ProfilePrivacySettings(
                    directMessagePolicy == null ? current.directMessagePolicy() : directMessagePolicy,
                    showFollowingList == null ? current.showFollowingList() : showFollowingList,
                    showFavoritesList == null ? current.showFavoritesList() : showFavoritesList,
                    showWalletEntry == null ? current.showWalletEntry() : showWalletEntry,
                    allowSearchIndexing == null ? current.allowSearchIndexing() : allowSearchIndexing,
                    showCampusBadge == null ? current.showCampusBadge() : showCampusBadge,
                    current.updatedAt(), current.version());
        }
    }
}
