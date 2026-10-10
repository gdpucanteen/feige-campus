package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 租户自定义角色（V72）。内置角色不入库：它们的权限集是代码目录里的固定事实。
 *
 * <p>权限键集不落在本聚合里（{@code admin_role_permission} 子表按角色整组替换），
 * 聚合只承载"这个角色叫什么、属于哪所学校、还能不能用"。防提权判定在应用层：
 * 权限集必须是操作者本人有效权限的子集，聚合无法看到操作者，不该假装能判。
 */
public record AdminRole(
        PublicId roleId,
        long tenantId,
        String name,
        String description,
        String status,
        PublicId createdBy,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_DISABLED = "DISABLED";

    private static final int NAME_MAX_LENGTH = 64;
    private static final int DESCRIPTION_MAX_LENGTH = 256;

    public AdminRole {
        Objects.requireNonNull(roleId, "roleId");
        if (tenantId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("角色归属租户非法: " + tenantId);
        }
        Objects.requireNonNull(name, "name");
        if (name.isBlank() || name.length() > NAME_MAX_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("角色名长度必须在 2 到 " + NAME_MAX_LENGTH + " 之间");
        }
        if (description != null && description.length() > DESCRIPTION_MAX_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("角色描述不得超过 " + DESCRIPTION_MAX_LENGTH + " 字符");
        }
        DomainGuard.requireState(STATUS_ACTIVE.equals(status) || STATUS_DISABLED.equals(status),
                ErrorCode.VALIDATION_FAILED, "角色状态非法");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (version < 1) {
            throw new IllegalStateException("AdminRole version 必须 >= 1");
        }
    }

    public static AdminRole create(PublicId roleId, long tenantId, String name, String description,
                                   PublicId createdBy, Instant now) {
        return new AdminRole(roleId, tenantId, name.trim(), description == null ? null : description.trim(),
                STATUS_ACTIVE, createdBy, now, now, 1L);
    }

    public AdminRole rename(String newName, String newDescription, Instant now) {
        return new AdminRole(roleId, tenantId,
                DomainGuard.requireNotNull(newName, ErrorCode.VALIDATION_FAILED, "角色名").trim(),
                newDescription == null ? null : newDescription.trim(),
                status, createdBy, createdAt, Objects.requireNonNull(now, "now"), version + 1);
    }

    public boolean active() {
        return STATUS_ACTIVE.equals(status);
    }

    /** 停用/恢复：停用的角色保留定义与指派行，但权限解析不再放行其键集。 */
    public AdminRole changeStatus(String nextStatus, Instant now) {
        DomainGuard.requireState(!nextStatus.equals(status), ErrorCode.CONFLICT, "角色已处于该状态");
        return new AdminRole(roleId, tenantId, name, description, nextStatus,
                createdBy, createdAt, Objects.requireNonNull(now, "now"), version + 1);
    }

    @Override
    public String toString() {
        return "AdminRole{" + roleId + ", tenant=" + tenantId + ", name=" + name
                + ", status=" + status + ", v" + version + '}';
    }
}
