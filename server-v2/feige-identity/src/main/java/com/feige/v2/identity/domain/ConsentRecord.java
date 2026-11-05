package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 用户协议同意事实（V-20 同意闭环，V144 {@code user_consent}，TENANT_OWNED）。
 *
 * <p>append-only：同一 {@code (accountId, docKey, docVersion)} 只记<b>首次</b>同意
 * （唯一键 {@code uk_user_consent} 裁决，撞键 = 幂等重放）；协议版本升级后再次同意落新行，
 * 历史行保留即举证链（PIPL 13/14 条 + 微信审核「同意可举证」）。没有撤回/改写入口——
 * 撤回同意后的营销面降级属设置中心范畴，不删除已落的同意事实。
 *
 * @param id         行主键（UUIDv7）
 * @param tenantId   同意发生时的校区（注册校区 / 再同意时的当前租户）
 * @param accountId  同意人账号
 * @param docKey     协议键（与 platform 上下文 agreement_document.doc_key 对应的字符串约定）
 * @param docVersion 同意的协议版本（= 落库时 agreement_document 当前 PUBLISHED 版本）
 * @param consentedAt 同意时刻（UTC，来自 TimeProvider）
 */
public record ConsentRecord(PublicId id, long tenantId, PublicId accountId,
                            String docKey, String docVersion, Instant consentedAt) {

    public ConsentRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(docKey, "docKey");
        Objects.requireNonNull(docVersion, "docVersion");
        Objects.requireNonNull(consentedAt, "consentedAt");
        if (tenantId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("user_consent.tenant_id 必须是正数（同意发生时的校区）");
        }
        if (docKey.isBlank() || docVersion.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("协议同意的 docKey/version 不能为空");
        }
    }
}
