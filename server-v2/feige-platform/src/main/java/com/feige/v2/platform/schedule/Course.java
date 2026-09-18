package com.feige.v2.platform.schedule;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code course} 行（V7）。
 *
 * <p>列对应：{@code id / tenant_id / code / name / teacher_id / credit DECIMAL(4,2) /
 * source(MANUAL/REGISTRY_IMPORT) / external_ref_ciphertext / version / created_at}。
 *
 * <p>{@code externalRef} 是教务系统原始行（密文列），只用于导入对账与争议，
 * 不出现在任何读接口。
 */
public record Course(
        PublicId id,
        long tenantId,
        String code,
        String name,
        PublicId teacherId,
        BigDecimal credit,
        String source,
        String externalRef,
        long version,
        Instant createdAt) {

    public static final String SOURCE_MANUAL = "MANUAL";
    public static final String SOURCE_REGISTRY_IMPORT = "REGISTRY_IMPORT";

    public Course {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(source, "source");
        if (credit != null && (credit.signum() < 0 || credit.precision() > 4 || credit.scale() > 2)) {
            throw new IllegalArgumentException("学分必须是 DECIMAL(4,2) 且非负: " + credit);
        }
    }

    public static Course imported(PublicId id, long tenantId, String code, String name, PublicId teacherId,
                                 BigDecimal credit, String externalRef, Instant createdAt) {
        return new Course(id, tenantId, code, name, teacherId, credit, SOURCE_REGISTRY_IMPORT, externalRef,
                1L, createdAt);
    }

    /** 导入只允许补齐缺失字段，不允许把人工维护的名字悄悄覆盖掉（{@code overwriteManual} 显式控制）。 */
    public Course mergedFromImport(String nextName, PublicId nextTeacherId, BigDecimal nextCredit,
                                   boolean overwriteManual) {
        if (SOURCE_MANUAL.equals(source) && !overwriteManual) {
            return this;
        }
        return new Course(id, tenantId, code,
                nextName == null || nextName.isBlank() ? name : nextName,
                nextTeacherId == null ? teacherId : nextTeacherId,
                nextCredit == null ? credit : nextCredit,
                source, externalRef, version + 1, createdAt);
    }
}
