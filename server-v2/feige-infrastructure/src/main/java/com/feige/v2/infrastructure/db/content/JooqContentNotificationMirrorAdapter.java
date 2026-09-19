package com.feige.v2.infrastructure.db.content;

import static com.feige.v2.infrastructure.db.content.ContentValues.bytes;
import static com.feige.v2.infrastructure.db.content.ContentValues.truncate;
import static com.feige.v2.infrastructure.db.content.ContentValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;

import com.feige.v2.content.port.NotificationMirrorPort;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@link NotificationMirrorPort} 的本地直连实现：落 V12 {@code content_notification_mirror} 表。
 *
 * <p><b>为什么直连落表而不是 fail-closed，也不是写 V1 的 {@code notification}</b>：
 * <ul>
 *   <li>{@code notification} 表以 {@code (recipient_id, dedupe_key)} 为主键且
 *       {@code recipient_id NOT NULL}，而 {@link MirroredContent} 是"存在一条新内容"的
 *       <b>无收件人</b>镜像事实——硬塞要伪造收件人，读路径立刻多出幽灵通知；</li>
 *   <li>端口语义是"镜像通知事实 + 按 (contentId, policyVersion) 精确失效"，
 *       本表主键 {@code (content_id, policy_version)} 与 {@link #evict} 一一对应，
 *       由平台上下文的投递器读取（它是平台通知事实的<b>输入</b>，不是收件箱）；</li>
 *   <li>正文永不入库：{@code safe_preview} 只存调用方按"最严格公开读者"生成的预览
 *       （闸门生效时即占位文案），超宽部分按展示语义截断（镜像预览允许只留前缀），
 *       绝不让 {@code VALIDATION_FAILED} 打断已成功的发布事务。</li>
 * </ul>
 *
 * <p>重镜像（同键再次 mirror，如编辑后重新发布）按主键更新预览与时刻：
 * {@code ON DUPLICATE KEY UPDATE} 只更新镜像字段，不吞冲突——与身份侧
 * {@code JooqIdempotentRequestLog#record} 同一套路。
 */
public final class JooqContentNotificationMirrorAdapter implements NotificationMirrorPort {

    private static final Table<?> MIRROR = table(name("content_notification_mirror"));
    private static final Field<byte[]> CONTENT_ID =
            field(name("content_notification_mirror", "content_id"), byte[].class);
    private static final Field<Long> POLICY_VERSION =
            field(name("content_notification_mirror", "policy_version"), Long.class);
    private static final Field<Long> TENANT_ID =
            field(name("content_notification_mirror", "tenant_id"), Long.class);
    private static final Field<byte[]> EXPOSED_AUTHOR_ID =
            field(name("content_notification_mirror", "exposed_author_id"), byte[].class);
    private static final Field<String> STATUS = field(name("content_notification_mirror", "status"), String.class);
    private static final Field<String> SAFE_PREVIEW =
            field(name("content_notification_mirror", "safe_preview"), String.class);
    private static final Field<LocalDateTime> MIRRORED_AT =
            field(name("content_notification_mirror", "mirrored_at"), LocalDateTime.class);

    /** 与 VARCHAR(512) 列对齐的入库上限：预览是展示性字段，截断而非拒绝。 */
    static final int PREVIEW_MAX_WIDTH = 512;

    private final DSLContext dsl;

    public JooqContentNotificationMirrorAdapter(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void mirror(MirroredContent mirrored) {
        Objects.requireNonNull(mirrored, "mirrored");
        String preview = requirePreview(mirrored.safePreview());
        dsl.insertInto(MIRROR)
                .set(CONTENT_ID, bytes(mirrored.contentId()))
                .set(POLICY_VERSION, mirrored.policyVersion())
                .set(TENANT_ID, mirrored.tenantId())
                .set(EXPOSED_AUTHOR_ID, bytes(mirrored.exposedAuthorId()))
                .set(STATUS, mirrored.status())
                .set(SAFE_PREVIEW, preview)
                .set(MIRRORED_AT, utc(mirrored.mirroredAt()))
                // 重镜像 = 同 (contentId, policyVersion) 刷新预览/状态/时刻；镜像字段全部更新，
                // 不存在"静默吞掉"的冲突分支。
                .onDuplicateKeyUpdate()
                .set(EXPOSED_AUTHOR_ID, bytes(mirrored.exposedAuthorId()))
                .set(STATUS, mirrored.status())
                .set(SAFE_PREVIEW, preview)
                .set(MIRRORED_AT, utc(mirrored.mirroredAt()))
                .execute();
    }

    @Override
    public void evict(PublicId contentId, long policyVersion) {
        Objects.requireNonNull(contentId, "contentId");
        dsl.deleteFrom(MIRROR)
                .where(CONTENT_ID.eq(bytes(contentId)))
                .and(POLICY_VERSION.eq(policyVersion))
                .execute();
    }

    private static String requirePreview(String safePreview) {
        if (safePreview == null || safePreview.isBlank()) {
            // MirroredContent 已在构造期校验；这里兜住直连调用方绕过 record 的路径。
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("通知镜像预览不能为空");
        }
        return truncate(safePreview, PREVIEW_MAX_WIDTH);
    }
}
