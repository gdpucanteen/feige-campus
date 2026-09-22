package com.feige.v2.platform.operation;

import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code board} 行（V7）。
 *
 * <p>列对应：{@code id / tenant_id / code / name / kind / verified_only / sort_order / active / version}。
 * 与契约 {@code Board}/@code BoardCreateRequest 的词表对应关系：<b>slug→code</b>、
 * <b>requiresVerification→verified_only</b>、<b>sortIndex→sort_order</b>；表上没有 description 与
 * updated_at 列，契约那两格因此没有落点（服务端对非空 description 响亮拒绝，不静默吞）。
 *
 * <p>契约 {@code AdminBoardState} 的 ACTIVE/INACTIVE 由 {@code active} 位推导（见
 * {@code JooqAdminReadGateway#BOARD_STATE}），不是独立列——这里用 boolean 表达同一事实。
 */
public record Board(
        PublicId id,
        long tenantId,
        String code,
        String name,
        String kind,
        boolean verifiedOnly,
        String description,
        int sortOrder,
        boolean active,
        long version) {

    public static final String KIND_NORMAL = "NORMAL";

    /** 表里的 kind 值域（V7 列注释）：建板块入口没有 kind 入参，缺省 NORMAL，其余值留给既有校准数据。 */
    public static final java.util.Set<String> KINDS =
            java.util.Set.of("NORMAL", "LOST_AND_FOUND", "ERRAND", "SECONDHAND", "SCHOOL");

    public Board {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(kind, "kind");
        if (!KINDS.contains(kind)) {
            throw new IllegalArgumentException("板块 kind 非法: " + kind);
        }
        if (sortOrder < 0 || sortOrder > 10_000) {
            throw new IllegalArgumentException("sortIndex 必须落在 0~10000: " + sortOrder);
        }
    }

    /** 建单入口：active=1（契约建单即生效），version 从 1 起。description 没有列，构造期直接拒绝非空值。 */
    public static Board create(PublicId id, long tenantId, String code, String name, boolean verifiedOnly,
                               int sortOrder, String description) {
        if (description != null && !description.isBlank()) {
            throw new IllegalArgumentException("board 表没有 description 列，非空描述没有落点");
        }
        return new Board(id, tenantId, code, name, KIND_NORMAL, verifiedOnly, null, sortOrder, true, 1L);
    }
}
