package com.feige.v2.platform.schedule;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code teacher} 行（V7）。
 *
 * <p>{@code teacher} 列对应：{@code id / tenant_id / display_name / department /
 * external_ref_ciphertext / created_at}。教师不是账号：没有登录能力、不占 {@code account} 表，
 * 只有展示名与院系；教务系统原始行留在密文列里仅用于对账。
 *
 * @param displayName 展示名（教务导入按 {@code display_name + department} 去重）
 */
public record Teacher(
        PublicId id,
        long tenantId,
        String displayName,
        String department,
        String externalRef,
        Instant createdAt) {

    public Teacher {
        Objects.requireNonNull(id, "id");
        if (displayName == null || displayName.isBlank() || displayName.length() > 64) {
            throw new IllegalArgumentException("教师展示名缺失或超过 64 字符");
        }
    }

    public static Teacher of(PublicId id, long tenantId, String displayName, String department,
                             String externalRef, Instant createdAt) {
        return new Teacher(id, tenantId, displayName.trim(), department == null ? null : department.trim(),
                externalRef, createdAt);
    }
}
