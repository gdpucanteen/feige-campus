package com.feige.v2.web.rest.admin;

import java.nio.ByteBuffer;
import java.util.UUID;

import com.feige.v2.content.port.AuthorQueryPort;
import com.feige.v2.kernel.anon.AnonymousPersona;
import com.feige.v2.kernel.anon.AnonymousPersonaGenerator;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手审核队列的卖家快照装配。
 *
 * <p>为什么不在 {@link V2AdminSecondhandReviewController.SellerView} 里写 static 工厂：
 * 出参闸门把"声明体里出现 null"的 static helper 一律当成可空读法，而本装配必然要给
 * {@code handle}/{@code verification}/{@code persona} 这些可选格填 null；工厂留在 record 里，
 * 必发格 {@code seller} 会被误判成"可空"。把装配挪到独立类，record 只保留数据形状，
 * 闸门看的是调用点的 {@code requirePresent}，可空判断回到它该在的地方。
 */
final class AdminSellerViews {

    private AdminSellerViews() {
    }

    static V2AdminSecondhandReviewController.SellerView from(AuthorQueryPort authors, PublicId sellerId,
                                                             long tenantId, boolean anonymous) {
        // verification / anonymousAvatar 都是可选格：身份侧读不到该账号行、或读不到认证态时，
        // 整键缺席（不是 null，更不是 500）。契约把 AuthorSnapshotPublic 的 required 收窄到只剩
        // authorId，正是为了不让"这一格没说"反过来把整页审核队列打死。
        var snapshot = authors.findAuthor(sellerId).orElse(null);
        AnonymousPersona persona = anonymous ? personaOf(authors, sellerId, tenantId) : null;
        return new V2AdminSecondhandReviewController.SellerView(sellerId.value(),
                snapshot == null ? null : snapshot.handle(),
                snapshot == null
                        ? AdminStateVocabulary.emitOrOmit("AuthorSnapshotPublic.verification", null)
                        : AdminStateVocabulary.emitOrOmit("AuthorSnapshotPublic.verification",
                                snapshot.verification() == null ? null : snapshot.verification().name()),
                persona == null ? null : persona.alias(),
                AdminStateVocabulary.emitOrOmit("AuthorSnapshotPublic.anonymousAvatar",
                        persona == null ? null : persona.avatarKey()),
                anonymous ? Boolean.TRUE : null);
    }

    /**
     * 二手匿名卖家的 persona：公开侧 {@code maskedSnapshot} 用的是按 (卖家, 学校) 稳定的别名 ID；
     * 管理端拿同一个 ID 走存量 persona 的确定性派生，得到与公开侧同源的别名与头像。
     * 不写库、不随机、不新增列；派生失败时 persona 缺席，页面回落真实卖家信息。
     */
    private static AnonymousPersona personaOf(AuthorQueryPort authors, PublicId sellerId, long tenantId) {
        try {
            PublicId pseudonymId = authors.pseudonymFor(sellerId, tenantId);
            if (pseudonymId == null) {
                return null;
            }
            UUID uuid = pseudonymId.uuid();
            ByteBuffer seed = ByteBuffer.allocate(16)
                    .putLong(uuid.getMostSignificantBits())
                    .putLong(uuid.getLeastSignificantBits());
            return AnonymousPersonaGenerator.legacyDerive(seed.array());
        } catch (RuntimeException malformed) {
            return null;
        }
    }
}
