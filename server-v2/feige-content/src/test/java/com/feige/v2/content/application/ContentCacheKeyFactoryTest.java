package com.feige.v2.content.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.id.PublicId;

/**
 * 列表/搜索缓存 key 的维度判别力（fullaudit-20261006 D-FA-075）：
 * cursor 与关键词曾用 {@code Integer.toHexString(hashCode())} 进 key——32 位哈希在
 * 同租户同读者类别下碰撞即串页/串词（"Aa" 与 "BB" 是教科书级同 2112 哈希对，
 * 可被有意构造）。修复后维度取 SHA-256 前 16 字节 hex，判别力与 key 长度兼得。
 */
class ContentCacheKeyFactoryTest {

    private final ContentCacheKeyFactory factory = new ContentCacheKeyFactory();

    private ViewerAccess verifiedViewer() {
        return new ViewerAccess(PublicId.random(), ActorRole.STUDENT, 7L,
                VerificationStatus.VERIFIED, 7L, 1L, Set.of());
    }

    private ContentListQuery feedWithCursor(String cursor) {
        return new ContentListQuery(ContentListQuery.Scope.FEED, 7L, null, null, null,
                cursor, 20, false);
    }

    @Test
    @DisplayName("经典 32 位哈希碰撞对（Aa/BB）不再共用同一个列表 key")
    void hashCollisionPairGetsDistinctListKeys() {
        ViewerAccess viewer = verifiedViewer();

        String keyAa = factory.list(7L, 3L, viewer, feedWithCursor("Aa"), null);
        String keyBb = factory.list(7L, 3L, viewer, feedWithCursor("BB"), null);

        assertThat(keyAa).isNotEqualTo(keyBb);
    }

    @Test
    @DisplayName("搜索关键词同理：碰撞对不再串词")
    void hashCollisionPairGetsDistinctSearchKeys() {
        ViewerAccess viewer = verifiedViewer();

        String keyAa = factory.search(7L, 3L, viewer, "Aa");
        String keyBb = factory.search(7L, 3L, viewer, "BB");

        assertThat(keyAa).isNotEqualTo(keyBb);
    }

    @Test
    @DisplayName("同输入稳定同 key（缓存命中的前提），且 null cursor 仍落 first 桶")
    void stableForSameInputAndFirstBucketForNullCursor() {
        ViewerAccess viewer = verifiedViewer();

        String first = factory.list(7L, 3L, viewer, feedWithCursor(null), null);
        String again = factory.list(7L, 3L, viewer, feedWithCursor(null), null);
        String withCursor = factory.list(7L, 3L, viewer, feedWithCursor("opaque-cursor"), null);

        assertThat(again).isEqualTo(first);
        assertThat(first).contains(":first:");
        assertThat(withCursor).isNotEqualTo(first);
    }

    @Test
    @DisplayName("维度替换不得破坏 key 的强制段：租户/策略版本/读者类别仍在 key 里")
    void keepsMandatorySegments() {
        ViewerAccess viewer = verifiedViewer();

        String key = factory.list(7L, 3L, viewer, feedWithCursor("Aa"), null);

        assertThat(key).startsWith("v2:content:7:3:VERIFIED_SAME_SCHOOL:list:feed:");
    }
}
