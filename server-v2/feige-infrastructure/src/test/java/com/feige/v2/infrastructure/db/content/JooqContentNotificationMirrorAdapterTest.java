package com.feige.v2.infrastructure.db.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.content.port.NotificationMirrorPort.MirroredContent;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@link JooqContentNotificationMirrorAdapter} 的 SQL 断言：镜像按
 * (content_id, policy_version) 主键落表/刷新，evict 精确删除该版本镜像；
 * 预览超宽按展示语义截断而不是打断发布事务。
 */
class JooqContentNotificationMirrorAdapterTest {

    private static final Instant T0 = Instant.parse("2026-09-18T08:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqContentNotificationMirrorAdapter adapter = new JooqContentNotificationMirrorAdapter(db.dsl());

    private MirroredContent mirror(String preview) {
        return new MirroredContent(PublicId.random(), 7L, 5L, PublicId.random(), "PUBLISHED", preview, T0);
    }

    @Test
    @DisplayName("mirror：绑定 contentId/policyVersion/tenant/公开作者/状态/预览/时刻，且带重镜像 upsert")
    void mirrorBindsAllColumns() {
        MirroredContent mirrored = mirror("[内容因学生认证策略不可见]");

        adapter.mirror(mirrored);

        RecordingDatabase.Executed insert = db.last();
        assertThat(insert.sql()).containsIgnoringCase("insert into `content_notification_mirror`");
        assertThat(insert.sql()).containsIgnoringCase("on duplicate key update");
        assertThat(insert.bindings()).contains(
                UuidBytes.toBytes(mirrored.contentId().uuid()),
                UuidBytes.toBytes(mirrored.exposedAuthorId().uuid()),
                7L, 5L, "PUBLISHED", "[内容因学生认证策略不可见]");
    }

    @Test
    @DisplayName("超宽预览截断到 512 入库：预览是展示性字段，截断优于打断已成功的发布")
    void longPreviewTruncated() {
        MirroredContent mirrored = mirror("预".repeat(600));

        adapter.mirror(mirrored);

        assertThat((String) db.lastBindings()[5]).hasSize(512);
    }

    @Test
    @DisplayName("evict：按 (contentId, policyVersion) 精确删除，策略版本不匹配的镜像不动")
    void evictDeletesExactlyOneVersion() {
        adapter.evict(PublicId.random(), 5L);

        assertThat(db.lastSql()).containsIgnoringCase("delete from `content_notification_mirror`");
        assertThat(db.wherePart()).contains("`content_id` = ?").contains("`policy_version` = ?");
        assertThat(db.lastBindings()).contains(5L);
    }

    @Test
    @DisplayName("空预览直连兜底：VALIDATION_FAILED（record 构造期已挡，这里防绕过路径）")
    void blankPreviewRejected() {
        org.assertj.core.api.Assertions.assertThatExceptionOfType(
                        com.feige.v2.kernel.error.V2Exception.class)
                .isThrownBy(() -> adapter.mirror(mirror("   ")))
                .satisfies(error -> assertThat(error.errorCode())
                        .isEqualTo(com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED));
        assertThat(db.statementCount()).isZero();
    }
}
