package com.feige.v2.infrastructure.db.social;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;

import com.feige.v2.content.port.BlockVisibilityPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link BlockVisibilityPort} 的 jOOQ 实现：直查 {@code user_block}（V55）。
 *
 * <p>双向 = blocker→viewer 与 viewer→blocker 两条 IN 谓词；一次页面候选
 * （≤50 作者）两次点查走 {@code uk_user_block_pair} / 部分索引，无需回表。
 */
public final class JooqBlockVisibilityAdapter implements BlockVisibilityPort {

    private static final Field<Long> TENANT_ID = field(name("user_block", "tenant_id"), Long.class);
    private static final Field<byte[]> BLOCKER_ID = field(name("user_block", "blocker_id"), byte[].class);
    private static final Field<byte[]> BLOCKED_ID = field(name("user_block", "blocked_id"), byte[].class);

    private final DSLContext dsl;

    public JooqBlockVisibilityAdapter(DSLContext dsl) {
        this.dsl = java.util.Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Set<PublicId> blockedAuthorIds(long tenantId, PublicId viewerId, Collection<PublicId> authorIds) {
        if (authorIds.isEmpty()) {
            return Set.of();
        }
        List<byte[]> candidates = authorIds.stream().distinct()
                .map(id -> UuidBytes.toBytes(id.uuid()))
                .toList();
        byte[] viewer = UuidBytes.toBytes(viewerId.uuid());
        // 我拉黑的 ∩ 候选；拉黑我的 ∩ 候选
        Set<PublicId> hit = new HashSet<>();
        hit.addAll(fetchBlocked(tenantId, viewer, BLOCKED_ID, BLOCKER_ID, candidates));
        hit.addAll(fetchBlocked(tenantId, viewer, BLOCKER_ID, BLOCKED_ID, candidates));
        return hit;
    }

    /** anchor=viewer 一侧固定，probe=候选一侧 IN 过滤，返回 probe 列的命中 ID。 */
    private List<PublicId> fetchBlocked(long tenantId, byte[] viewer,
                                        Field<byte[]> anchor, Field<byte[]> probe,
                                        List<byte[]> candidates) {
        return dsl.select(probe).from(DSL.table(name("user_block")))
                .where(TENANT_ID.eq(tenantId))
                .and(anchor.eq(viewer))
                .and(probe.in(candidates))
                .fetch(row -> PublicId.parse(UuidBytes.toString(
                        java.util.Objects.requireNonNull(row.get(probe), "user_block probe id"))));
    }
}
