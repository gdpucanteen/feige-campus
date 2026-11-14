package com.feige.v2.platform.operation;

import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code board} 行（V7）。
 *
 * <p>列对应：{@code id / tenant_id / code / name / description / kind / verified_only / sort_order / active / version}。
 * 与契约 {@code Board}/{@code BoardCreateRequest} 的词表对应关系：<b>slug→code</b>、
 * <b>requiresVerification→verified_only</b>、<b>sortIndex→sort_order</b>；{@code description}
 * 自 V156 起是真实列（可空、≤200 字）。表上仍没有 updated_at，契约那格继续没有落点。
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

    /** 与契约 {@code Board.description} / V156 列宽同源：200 字，超出即请求错误。 */
    public static final int MAX_DESCRIPTION_CHARS = 200;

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
        if (description != null && description.length() > MAX_DESCRIPTION_CHARS) {
            throw new IllegalArgumentException("板块描述 长度不得超过 " + MAX_DESCRIPTION_CHARS);
        }
    }

    /** 建单入口：active=1（契约建单即生效），version 从 1 起；空白描述归一为 null。 */
    public static Board create(PublicId id, long tenantId, String code, String name, boolean verifiedOnly,
                               int sortOrder, String description) {
        String normalised = description == null || description.isBlank() ? null : description.trim();
        return new Board(id, tenantId, code, name, KIND_NORMAL, verifiedOnly, normalised, sortOrder, true, 1L);
    }

    /**
     * 编辑入口（V157）：code（slug）与 kind 是板块身份，建后不改；只接受管理员真正能改的五格——
     * 名称、描述、仅认证可发帖、排序、上下线。空白描述归一为 null，超长由构造器拒绝。
     */
    public Board withEdits(String editedName, String editedDescription, boolean editedVerifiedOnly,
                           int editedSortOrder, boolean editedActive) {
        Objects.requireNonNull(editedName, "name");
        String normalised = editedDescription == null || editedDescription.isBlank()
                ? null : editedDescription.trim();
        return new Board(id, tenantId, code, editedName, kind, editedVerifiedOnly, normalised, editedSortOrder,
                editedActive, version);
    }

    /** 仓储乐观锁回写后，服务层返回的实体版本号随行 +1。 */
    public Board withVersion(long nextVersion) {
        return new Board(id, tenantId, code, name, kind, verifiedOnly, description, sortOrder, active,
                nextVersion);
    }

    /** 管理端上下线动作与契约 {@code AdminBoardState} 的唯一映射点。 */
    public String state() {
        return active ? "ACTIVE" : "INACTIVE";
    }
}
