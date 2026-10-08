package com.feige.v2.commerce.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository.ConfigRow;
import com.feige.v2.commerce.port.ErrandFulfillmentConfigRepository.ConfigStatus;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 跑腿履约配置中心（E08）：草稿 → 发布 → 回滚的版本链。
 *
 * <p>不变量：
 * <ul>
 *   <li>payload 的全部依赖规则由 {@link ErrandFulfillmentPolicy} 的构造校验兜底
 *       （DISABLED 不得有最少张数、时长 1–720 小时、码错误上限 3–10 等）——本服务不再复制一套规则，
 *       保存/发布时都构造一次 Policy，构造不过就是配置非法；</li>
 *   <li>DRAFT 不占发布版本号（version=0）；publish 分配 {@code maxPublishedVersion+1}，
 *       同租户唯一索引 {@code (tenant_id, version)} 是并发发布的最终裁决；</li>
 *   <li>发布/回滚不改写历史行：PUBLISHED→SUPERSEDED 由本服务显式推进，回滚 = 以历史 payload
 *       发布新版本；</li>
 *   <li>历史订单永远用订单行上的快照（V37 列）；配置中心只影响新订单的快照来源。</li>
 * </ul>
 */
public class ErrandFulfillmentConfigService {

    private final ErrandFulfillmentConfigRepository configs;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public ErrandFulfillmentConfigService(ErrandFulfillmentConfigRepository configs, TimeProvider time,
                                          UnitOfWork unitOfWork) {
        this.configs = Objects.requireNonNull(configs, "configs");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /** 配置负载（与契约 {@code ErrandFulfillmentConfigPayload} 逐字段对应）。 */
    public record ConfigPayload(String pickupEvidenceReq, int pickupEvidenceMin, int pickupEvidenceMax,
                                String deliveryEvidenceReq, int deliveryEvidenceMin, int deliveryEvidenceMax,
                                int phoneVisibleMinutes, int autoCompleteHours, int receiptCodeMaxAttempts,
                                int evidenceRetentionDays, int postSaleWindowDays, boolean riskExempt) {

        ErrandEvidencePolicy pickupPolicy() {
            return policyOf(pickupEvidenceReq, pickupEvidenceMin, pickupEvidenceMax);
        }

        ErrandEvidencePolicy deliveryPolicy() {
            return policyOf(deliveryEvidenceReq, deliveryEvidenceMin, deliveryEvidenceMax);
        }

        private static ErrandEvidencePolicy policyOf(String requirement, int min, int max) {
            return new ErrandEvidencePolicy(requireEnum(requirement), min, max);
        }

        private static ErrandEvidenceRequirement requireEnum(String raw) {
            if (raw == null) {
                throw ErrorCode.VALIDATION_FAILED.of("证据策略词表非法: null");
            }
            try {
                return ErrandEvidenceRequirement.valueOf(raw);
            } catch (IllegalArgumentException unknown) {
                throw ErrorCode.VALIDATION_FAILED.of("证据策略词表非法: " + raw);
            }
        }

        /** 依赖规则在这里经 {@link ErrandFulfillmentPolicy} 构造校验一次性兜底；非法组合翻成 422。 */
        public ErrandFulfillmentPolicy toPolicy(int policyVersion) {
            try {
                return new ErrandFulfillmentPolicy(policyVersion, pickupPolicy(), deliveryPolicy(),
                        phoneVisibleMinutes, autoCompleteHours, receiptCodeMaxAttempts, evidenceRetentionDays,
                        postSaleWindowDays, riskExempt);
            } catch (V2Exception malformed) {
                if (malformed.errorCode() == ErrorCode.VALIDATION_FAILED) {
                    // 配置的依赖违规不是"请求格式错"而是"策略不合法"：契约把它钉在 422
                    // （ERRAND_EVIDENCE_POLICY_VIOLATED），让页面能按 422 提示改配置而不是当 500/400 重试。
                    throw ErrorCode.ERRAND_EVIDENCE_POLICY_VIOLATED.of(malformed.getMessage());
                }
                throw malformed;
            }
        }

        /** 规范化串（checksum 的输入；字段顺序固定，只服务对账，不是安全机制）。 */
        String canonical() {
            return pickupEvidenceReq + '|' + pickupEvidenceMin + '|' + pickupEvidenceMax
                    + '|' + deliveryEvidenceReq + '|' + deliveryEvidenceMin + '|' + deliveryEvidenceMax
                    + '|' + phoneVisibleMinutes + '|' + autoCompleteHours + '|' + receiptCodeMaxAttempts
                    + '|' + evidenceRetentionDays + '|' + postSaleWindowDays + '|' + riskExempt;
        }
    }

    /** 配置视图（与契约 {@code ErrandFulfillmentConfigView} 逐字段对应）。 */
    public record ConfigView(PublicId id, int version, ConfigStatus status, ConfigPayload payload,
                             String changeReason, PublicId createdBy, PublicId approvedBy, String checksum,
                             Instant createdAt, Instant publishedAt) {
    }

    // ------------------------------------------------------------------ 写用例

    /** 落草稿：不占版本号；payload 非法当场 422（含词表外策略与依赖违规）。 */
    public ConfigView draft(long tenantId, ConfigPayload payload, String changeReason, PublicId author,
                            String traceId) {
        Objects.requireNonNull(payload, "payload");
        return unitOfWork.inTransaction(() -> {
            payload.toPolicy(1);
            Instant now = time.now();
            ConfigRow row = new ConfigRow(PublicId.random(), tenantId, 0, ConfigStatus.DRAFT,
                    payload.pickupEvidenceReq(), payload.pickupEvidenceMin(), payload.pickupEvidenceMax(),
                    payload.deliveryEvidenceReq(), payload.deliveryEvidenceMin(), payload.deliveryEvidenceMax(),
                    payload.phoneVisibleMinutes(), payload.autoCompleteHours(), payload.receiptCodeMaxAttempts(),
                    payload.evidenceRetentionDays(), payload.postSaleWindowDays(), payload.riskExempt(),
                    requireReason(changeReason), author, null, sha256(payload.canonical()), now, null, 1L);
            Invariant.check(configs.insert(row), ErrorCode.CONFLICT, "配置草稿落库冲突，请重试");
            return viewOf(row);
        });
    }

    /**
     * 发布草稿：重校验 payload → 分配 {@code maxPublishedVersion+1} → DRAFT 置 PUBLISHED、
     * 旧 PUBLISHED 置 SUPERSEDED。两步在同一工作单元；并发发布由唯一索引裁决，输家 409。
     */
    public ConfigView publish(long tenantId, PublicId draftId, PublicId approver, String traceId) {
        return unitOfWork.inTransaction(() -> {
            ConfigRow draft = configs.find(tenantId, draftId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("配置草稿不存在: " + draftId));
            Invariant.check(draft.status() == ConfigStatus.DRAFT, ErrorCode.CONFLICT,
                    "只有草稿可以发布（当前 " + draft.status() + "）");
            ConfigPayload payload = payloadOf(draft);
            payload.toPolicy(1);
            int nextVersion = configs.maxPublishedVersion(tenantId) + 1;
            Instant now = time.now();
            // 旧发布行先退位：如果这一步的 CAS 落败，说明有并发发布，让调用方重读重试。
            configs.findByStatus(tenantId, ConfigStatus.PUBLISHED).forEach(published -> {
                ConfigRow superseded = new ConfigRow(published.id(), tenantId, published.version(),
                        ConfigStatus.SUPERSEDED, published.pickupEvidenceReq(), published.pickupEvidenceMin(),
                        published.pickupEvidenceMax(), published.deliveryEvidenceReq(),
                        published.deliveryEvidenceMin(), published.deliveryEvidenceMax(),
                        published.phoneVisibleMinutes(), published.autoCompleteHours(),
                        published.receiptCodeMaxAttempts(), published.evidenceRetentionDays(),
                        published.postSaleWindowDays(), published.riskExempt(), published.changeReason(),
                        published.createdBy(), published.approvedBy(), published.checksum(),
                        published.createdAt(), published.publishedAt(), published.rowVersion() + 1);
                Invariant.check(configs.compareAndSet(superseded, published.rowVersion()),
                        ErrorCode.CONFLICT, "有并发发布正在进行，请重试");
            });
            ConfigRow publishedRow = new ConfigRow(draft.id(), tenantId, nextVersion, ConfigStatus.PUBLISHED,
                    draft.pickupEvidenceReq(), draft.pickupEvidenceMin(), draft.pickupEvidenceMax(),
                    draft.deliveryEvidenceReq(), draft.deliveryEvidenceMin(), draft.deliveryEvidenceMax(),
                    draft.phoneVisibleMinutes(), draft.autoCompleteHours(), draft.receiptCodeMaxAttempts(),
                    draft.evidenceRetentionDays(), draft.postSaleWindowDays(), draft.riskExempt(),
                    draft.changeReason(), draft.createdBy(), approver, draft.checksum(), draft.createdAt(),
                    now, draft.rowVersion() + 1);
            Invariant.check(configs.compareAndSet(publishedRow, draft.rowVersion()),
                    ErrorCode.CONFLICT, "配置草稿已被并发修改，请重试");
            return viewOf(publishedRow);
        });
    }

    /**
     * 回滚：以 {@code toVersion} 历史行的 payload 发布新版本（version = max+1），不改写旧行。
     * toVersion 不是当前发布版本时同样成立——允许"跳回任意历史版本"。
     */
    public ConfigView rollback(long tenantId, int toVersion, String changeReason, PublicId approver,
                               String traceId) {
        return unitOfWork.inTransaction(() -> {
            Invariant.check(toVersion >= 1, ErrorCode.VALIDATION_FAILED, "回滚目标版本非法: " + toVersion);
            ConfigRow target = configs.history(tenantId, Integer.MAX_VALUE).stream()
                    .filter(row -> row.version() == toVersion)
                    .filter(row -> row.status() != ConfigStatus.DRAFT)
                    .findFirst()
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("回滚目标版本不存在: " + toVersion));
            ConfigPayload payload = payloadOf(target);
            payload.toPolicy(1);
            int nextVersion = configs.maxPublishedVersion(tenantId) + 1;
            Instant now = time.now();
            configs.findByStatus(tenantId, ConfigStatus.PUBLISHED).forEach(published -> {
                if (published.id().equals(target.id())) {
                    return;
                }
                ConfigRow superseded = new ConfigRow(published.id(), tenantId, published.version(),
                        ConfigStatus.SUPERSEDED, published.pickupEvidenceReq(), published.pickupEvidenceMin(),
                        published.pickupEvidenceMax(), published.deliveryEvidenceReq(),
                        published.deliveryEvidenceMin(), published.deliveryEvidenceMax(),
                        published.phoneVisibleMinutes(), published.autoCompleteHours(),
                        published.receiptCodeMaxAttempts(), published.evidenceRetentionDays(),
                        published.postSaleWindowDays(), published.riskExempt(), published.changeReason(),
                        published.createdBy(), published.approvedBy(), published.checksum(),
                        published.createdAt(), published.publishedAt(), published.rowVersion() + 1);
                Invariant.check(configs.compareAndSet(superseded, published.rowVersion()),
                        ErrorCode.CONFLICT, "有并发发布正在进行，请重试");
            });
            // 回滚行是"新身份、旧 payload"：change_reason 记录回滚语义，approvedBy 是本次回滚者。
            ConfigRow rolled = new ConfigRow(PublicId.random(), tenantId, nextVersion, ConfigStatus.PUBLISHED,
                    target.pickupEvidenceReq(), target.pickupEvidenceMin(), target.pickupEvidenceMax(),
                    target.deliveryEvidenceReq(), target.deliveryEvidenceMin(), target.deliveryEvidenceMax(),
                    target.phoneVisibleMinutes(), target.autoCompleteHours(), target.receiptCodeMaxAttempts(),
                    target.evidenceRetentionDays(), target.postSaleWindowDays(), target.riskExempt(),
                    requireReason(changeReason), approver, approver, target.checksum(), now, now, 1L);
            Invariant.check(configs.insert(rolled), ErrorCode.CONFLICT, "回滚版本落库冲突，请重试");
            return viewOf(rolled);
        });
    }

    // ------------------------------------------------------------------ 读用例

    public Optional<ConfigView> published(long tenantId) {
        return configs.findPublished(tenantId).map(this::viewOf);
    }

    /** 当前发布行对应的履约策略（placeOrder 冻结快照的来源）；无发布行回 empty（调用方用内置缺省）。 */
    public Optional<ErrandFulfillmentPolicy> publishedPolicy(long tenantId) {
        return configs.findPublished(tenantId).map(row -> payloadOf(row).toPolicy(row.version()));
    }

    public List<ConfigView> drafts(long tenantId) {
        return configs.findByStatus(tenantId, ConfigStatus.DRAFT).stream().map(this::viewOf).toList();
    }

    public List<ConfigView> history(long tenantId) {
        return configs.history(tenantId, 50).stream().map(this::viewOf).toList();
    }

    // ------------------------------------------------------------------ 内部

    private static ConfigPayload payloadOf(ConfigRow row) {
        return new ConfigPayload(row.pickupEvidenceReq(), row.pickupEvidenceMin(), row.pickupEvidenceMax(),
                row.deliveryEvidenceReq(), row.deliveryEvidenceMin(), row.deliveryEvidenceMax(),
                row.phoneVisibleMinutes(), row.autoCompleteHours(), row.receiptCodeMaxAttempts(),
                row.evidenceRetentionDays(), row.postSaleWindowDays(), row.riskExempt());
    }

    private ConfigView viewOf(ConfigRow row) {
        return new ConfigView(row.id(), row.version(), row.status(), payloadOf(row), row.changeReason(),
                row.createdBy(), row.approvedBy(), row.checksum(), row.createdAt(), row.publishedAt());
    }

    private static String requireReason(String reason) {
        if (reason == null || reason.trim().length() < 2 || reason.trim().length() > 500) {
            throw ErrorCode.VALIDATION_FAILED.of("changeReason 必填且长度必须落在 2~500");
        }
        return reason.trim();
    }

    private static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw ErrorCode.INTERNAL_ERROR.of("SHA-256 在当前 JVM 不可用");
        }
    }
}
