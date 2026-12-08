package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Locale;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JooqSellerFollowRepositoryTest {

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqSellerFollowRepository repository = new JooqSellerFollowRepository(db.dsl());
    private final PublicId follower = PublicId.random();
    private final PublicId seller = PublicId.random();

    @Test
    @DisplayName("find 必须把 tenant/follower/seller 同时下推 SQL")
    void findIsTenantScoped() {
        db.enqueueEmptySelect();
        assertThat(repository.find(7201L, follower, seller)).isEmpty();
        assertThat(db.wherePart()).contains("`tenant_id` = ?", "`follower_id` = ?", "`seller_id` = ?");
        // 尾位 1L 是 MySQL 方言下 LIMIT 的绑定值：单行读已显式限 1，不是多出来的谓词
        assertThat(db.lastBindings()).containsExactly(7201L, UuidBytes.toBytes(follower.uuid()),
                UuidBytes.toBytes(seller.uuid()), 1L);
    }

    @Test
    @DisplayName("remove 必须只删除当前租户关系，不能误删别校同 pair")
    void removeIsTenantScoped() {
        db.enqueueUpdateCount(1);
        assertThat(repository.remove(7201L, follower, seller)).isTrue();
        assertThat(db.wherePart()).contains("`tenant_id` = ?", "`follower_id` = ?", "`seller_id` = ?");
        assertThat(db.lastBindings()).containsExactly(7201L, UuidBytes.toBytes(follower.uuid()),
                UuidBytes.toBytes(seller.uuid()));
    }

    @Test
    @DisplayName("upsert 撞唯一键后的回读也限定租户，不能把别校关系当成本校已关注")
    void duplicateFallbackReadIsTenantScoped() {
        db.enqueueDuplicateKey("uk_seller_follow_tenant_pair");
        db.enqueueEmptySelect();
        assertThatThrownBy(() -> repository.upsert(7201L, follower, seller,
                java.time.Instant.parse("2026-11-25T00:00:00Z"))).isInstanceOf(RuntimeException.class);
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("from `seller_follow`");
        assertThat(db.wherePart()).contains("`tenant_id` = ?", "`follower_id` = ?", "`seller_id` = ?");
    }
}
