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
import com.feige.v2.commerce.domain.errand.ErrandOperationSettings;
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
 *       保存/发布时都构造一次 Policy，构造不过就是配置非法；费用区间（起送价/上限）的依赖规则
 *       在 {@link ConfigPayload#validateFeeBounds()} 校验，违规 422（ERRAND_FEE_POLICY_VIOLATED）；</li>
 *   <li>DRAFT 不占发布版本号（version=0）；publish 分配 {@code maxPublishedVersion+1}，
 *       同租户唯一索引 {@code (tenant_id, version)} 是并发发布的最终裁决；SCHEDULED 行占用版本号；</li>
 *   <li>发布/回滚不改写历史行：活行退位由本服务显式推进，回滚 = 以历史 payload 发布新版本；</li>
 *   <li>发布可携带未来 effectiveAt：草稿落 SCHEDULED（不动当前 PUBLISHED，当前配置继续生效到点）；
 *       立即发布/回滚会把 PUBLISHED 与 SCHEDULED 一起退位——新发布覆盖待生效，单租户不变量是
 *       「至多一条 PUBLISHED + 至多一条 SCHEDULED」；SCHEDULED 到点由调度 worker 经
 *       {@link #activateDueConfigs} 原子切换；</li>
 *   <li>历史订单永远用订单行上的快照（V37/V147 列）；配置中心只影响新订单的快照来源；
 *       费用区间只在下单时对当前发布配置做闸门校验，不进订单快照；</li>
 *   <li>运营参数（V147，{@link ErrandOperationSettings}）分两类：接单/取货/送达窗口与抽成/违约比例
 *       决定在途单的期限和钱，下单冻结；其余是当下动作的闸门，发布即生效。</li>
 * </ul>
 */
public class ErrandFulfillmentConfigService {

    private volatile com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions, "actionDecisions");
    }

    /** 费用区间闸门（V98）：下单时跑腿费必须落在 [minFeeMinor, maxFeeMinor]。 */
    public record FeeBounds(long minFeeMinor, long maxFeeMinor) {
        public FeeBounds {
            if (minFeeMinor < 0 || maxFeeMinor < 0) {
                throw ErrorCode.VALIDATION_FAILED.of("费用区间不能为负");
            }
        }
    }

    private final ErrandFulfillmentConfigRepository configs;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public ErrandFulfillmentConfigService(ErrandFulfillmentConfigRepository configs, TimeProvider time,
                                          UnitOfWork unitOfWork) {
        this.configs = Objects.requireNonNull(configs, "configs");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /**
     * 配置负载（与契约 {@code ErrandFulfillmentConfigPayload} 逐字段对应；{@code operations} 是 V147
     * 运营参数组，契约里平铺）。
     */
    public record ConfigPayload(String pickupEvidenceReq, int pickupEvidenceMin, int pickupEvidenceMax,
                                String deliveryEvidenceReq, int deliveryEvidenceMin, int deliveryEvidenceMax,
                                int phoneVisibleMinutes, int autoCompleteHours, int receiptCodeMaxAttempts,
                                int evidenceRetentionDays, int postSaleWindowDays, boolean riskExempt,
                                long minFeeMinor, long maxFeeMinor,
                                int quoteBaseFeeMinor, int quotePerKmFeeMinor,
                                int urgeCooldownMinutes,
                                ErrandOperationSettings operations) {

        /** 契约 {@code feeAmountMinor.maximum}（V2 平台口径上限，P2-15）：配置上限不得越过它。 */
        public static final long FEE_MINOR_PLATFORM_MAX = 10_000_000L;

        /** 建议价公式版本（V100 静态系数版）：起步价含首公里，超出部分按计费公里线性加价。 */
        public static final String QUOTE_FORMULA_VERSION = "V1";

        public ConfigPayload {
            Objects.requireNonNull(operations, "operations");
        }

        /** 不声明运营参数的负载：运营参数组取 {@link ErrandOperationSettings#DEFAULTS}。 */
        public ConfigPayload(String pickupEvidenceReq, int pickupEvidenceMin, int pickupEvidenceMax,
                             String deliveryEvidenceReq, int deliveryEvidenceMin, int deliveryEvidenceMax,
                             int phoneVisibleMinutes, int autoCompleteHours, int receiptCodeMaxAttempts,
                             int evidenceRetentionDays, int postSaleWindowDays, boolean riskExempt,
                             long minFeeMinor, long maxFeeMinor,
                             int quoteBaseFeeMinor, int quotePerKmFeeMinor,
                             int urgeCooldownMinutes) {
            this(pickupEvidenceReq, pickupEvidenceMin, pickupEvidenceMax, deliveryEvidenceReq, deliveryEvidenceMin,
                    deliveryEvidenceMax, phoneVisibleMinutes, autoCompleteHours, receiptCodeMaxAttempts,
                    evidenceRetentionDays, postSaleWindowDays, riskExempt, minFeeMinor, maxFeeMinor,
                    quoteBaseFeeMinor, quotePerKmFeeMinor, urgeCooldownMinutes, ErrandOperationSettings.DEFAULTS);
        }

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

        /**
         * 费用区间依赖规则：1 ≤ 起送价 ≤ 上限 ≤ 平台口径上限。违规 422
         * （ERRAND_FEE_POLICY_VIOLATED），与证据依赖违规同级——页面按改配置提示。
         */
        public void validateFeeBounds() {
            if (minFeeMinor < 1 || minFeeMinor > FEE_MINOR_PLATFORM_MAX) {
                throw ErrorCode.ERRAND_FEE_POLICY_VIOLATED
                        .of("起送价（分）必须落在 1~" + FEE_MINOR_PLATFORM_MAX + ": " + minFeeMinor);
            }
            if (maxFeeMinor < 1 || maxFeeMinor > FEE_MINOR_PLATFORM_MAX) {
                throw ErrorCode.ERRAND_FEE_POLICY_VIOLATED
                        .of("跑腿费上限（分）必须落在 1~" + FEE_MINOR_PLATFORM_MAX + ": " + maxFeeMinor);
            }
            if (minFeeMinor > maxFeeMinor) {
                throw ErrorCode.ERRAND_FEE_POLICY_VIOLATED
                        .of("起送价（" + minFeeMinor + " 分）不得高于跑腿费上限（" + maxFeeMinor + " 分）");
            }
            if (quoteBaseFeeMinor < 0 || quotePerKmFeeMinor < 0) {
                throw ErrorCode.ERRAND_FEE_POLICY_VIOLATED
                        .of("建议价系数不得为负: base=" + quoteBaseFeeMinor + ", perKm=" + quotePerKmFeeMinor);
            }
            if (urgeCooldownMinutes < 0 || urgeCooldownMinutes > 1440) {
                throw ErrorCode.ERRAND_FEE_POLICY_VIOLATED
                        .of("催单冷却窗（分钟）必须落在 0~1440: " + urgeCooldownMinutes);
            }
        }

        /**
         * 悬赏建议价（V100 静态系数公式 V1）：起步价含首公里，超出部分按计费公里线性加价，
         * 结果夹在费用区间内（与下单闸门同源，引用价永不越界）。
         *
         * @return 建议价（分）；入参为计费公里数（≥1，调用方负责向上取整）
         */
        public long suggestedFeeMinor(int billedKm, FeeBounds bounds) {
            long raw = (long) quoteBaseFeeMinor + (long) Math.max(0, billedKm - 1) * quotePerKmFeeMinor;
            return Math.max(bounds.minFeeMinor(), Math.min(bounds.maxFeeMinor(), raw));
        }

        /** 依赖规则在这里经 {@link ErrandFulfillmentPolicy} 构造校验一次性兜底；非法组合翻成 422。 */
        public ErrandFulfillmentPolicy toPolicy(int policyVersion) {
            try {
                return new ErrandFulfillmentPolicy(policyVersion, pickupPolicy(), deliveryPolicy(),
                        phoneVisibleMinutes, autoCompleteHours, receiptCodeMaxAttempts, evidenceRetentionDays,
                        postSaleWindowDays, riskExempt, operations.acceptWindowMinutes(),
                        operations.pickupWindowMinutes(), operations.deliveryWindowMinutes(),
                        operations.platformCommissionBps(), operations.effectiveRiderDefaultBps());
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
                    + '|' + evidenceRetentionDays + '|' + postSaleWindowDays + '|' + riskExempt
                    + '|' + minFeeMinor + '|' + maxFeeMinor
                    + '|' + quoteBaseFeeMinor + '|' + quotePerKmFeeMinor
                    + '|' + urgeCooldownMinutes
                    + '|' + operations.acceptWindowMinutes() + '|' + operations.pickupWindowMinutes()
                    + '|' + operations.deliveryWindowMinutes() + '|' + operations.platformCommissionBps()
                    + '|' + operations.riderDefaultBps() + '|' + operations.riderDefaultEnabled()
                    + '|' + operations.riderDailyQuota() + '|' + operations.riderMaxDistanceMeters()
                    + '|' + operations.receiptCodeLockMinutes() + '|' + operations.receiptRegenerateCooldownSeconds()
                    + '|' + operations.locationStaleMinutes() + '|' + operations.locationJumpMeters()
                    + '|' + operations.urgeMaxPerOrder() + '|' + operations.itemValueCeilingMinor();
        }
    }

    /** 配置视图（与契约 {@code ErrandFulfillmentConfigView} 逐字段对应）。 */
    public record ConfigView(PublicId id, int version, ConfigStatus status, ConfigPayload payload,
                             String changeReason, PublicId createdBy, PublicId approvedBy, String checksum,
                             Instant createdAt, Instant publishedAt, Instant effectiveAt) {
    }

    // ------------------------------------------------------------------ 写用例

    /** 落草稿：不占版本号；payload 非法当场 422（含词表外策略与依赖违规）。 */
    public ConfigView draft(long tenantId, ConfigPayload payload, String changeReason, PublicId author,
                            String traceId) {
        Objects.requireNonNull(payload, "payload");
        return unitOfWork.inTransaction(() -> {
            payload.validateFeeBounds();
            payload.toPolicy(1);
            Instant now = time.now();
            ConfigRow row = new ConfigRow(PublicId.random(), tenantId, 0, ConfigStatus.DRAFT,
                    payload.pickupEvidenceReq(), payload.pickupEvidenceMin(), payload.pickupEvidenceMax(),
                    payload.deliveryEvidenceReq(), payload.deliveryEvidenceMin(), payload.deliveryEvidenceMax(),
                    payload.phoneVisibleMinutes(), payload.autoCompleteHours(), payload.receiptCodeMaxAttempts(),
                    payload.evidenceRetentionDays(), payload.postSaleWindowDays(), payload.riskExempt(),
                    payload.minFeeMinor(), payload.maxFeeMinor(), null,
                    payload.quoteBaseFeeMinor(), payload.quotePerKmFeeMinor(),
                    payload.urgeCooldownMinutes(), payload.operations(),
                    requireReason(changeReason), author, null, sha256(payload.canonical()), now, null, 1L);
            Invariant.check(configs.insert(row), ErrorCode.CONFLICT, "配置草稿落库冲突，请重试");
            return viewOf(row);
        });
    }

    /**
     * 发布草稿：重校验 payload → 分配 {@code maxPublishedVersion+1}。
     *
     * <p>{@code effectiveAt == null}（立即发布）：PUBLISHED 与 SCHEDULED 活行全部退位 SUPERSEDED，
     * 草稿落 PUBLISHED，下一笔订单即用新配置；{@code effectiveAt} 在未来：只有 SCHEDULED 活行退位
     * （撤销原定时刻），草稿落 SCHEDULED——当前 PUBLISHED 保持生效到点，不会出现无配置 503 窗口；
     * {@code effectiveAt} 不在未来：422。并发发布由唯一索引与 CAS 裁决，输家 409。
     */
    public ConfigView publish(long tenantId, PublicId draftId, PublicId approver, Instant effectiveAt,
                              String traceId) {
        return unitOfWork.inTransaction(() -> {
            ConfigRow draft = configs.find(tenantId, draftId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("配置草稿不存在: " + draftId));
            Invariant.check(draft.status() == ConfigStatus.DRAFT, ErrorCode.CONFLICT,
                    "只有草稿可以发布（当前 " + draft.status() + "）");
            ConfigPayload payload = payloadOf(draft);
            payload.validateFeeBounds();
            payload.toPolicy(1);
            Instant now = time.now();
            boolean scheduled = effectiveAt != null;
            if (scheduled) {
                Invariant.check(effectiveAt.isAfter(now), ErrorCode.VALIDATION_FAILED,
                        "定时生效时刻必须晚于当前时刻: " + effectiveAt);
            }
            int nextVersion = configs.maxPublishedVersion(tenantId) + 1;
            if (!scheduled) {
                supersedeLive(tenantId, row -> false);
            } else {
                // 定时发布只撤销"原定的待生效行"；当前 PUBLISHED 继续生效到点。
                configs.findByStatus(tenantId, ConfigStatus.SCHEDULED).forEach(pending -> {
                    ConfigRow superseded = withStatus(pending, ConfigStatus.SUPERSEDED,
                            pending.publishedAt(), pending.rowVersion() + 1);
                    Invariant.check(configs.compareAndSet(superseded, pending.rowVersion()),
                            ErrorCode.CONFLICT, "有并发发布正在进行，请重试");
                });
            }
            ConfigRow publishedRow = new ConfigRow(draft.id(), tenantId, nextVersion,
                    scheduled ? ConfigStatus.SCHEDULED : ConfigStatus.PUBLISHED,
                    draft.pickupEvidenceReq(), draft.pickupEvidenceMin(), draft.pickupEvidenceMax(),
                    draft.deliveryEvidenceReq(), draft.deliveryEvidenceMin(), draft.deliveryEvidenceMax(),
                    draft.phoneVisibleMinutes(), draft.autoCompleteHours(), draft.receiptCodeMaxAttempts(),
                    draft.evidenceRetentionDays(), draft.postSaleWindowDays(), draft.riskExempt(),
                    draft.minFeeMinor(), draft.maxFeeMinor(), scheduled ? effectiveAt : null,
                    draft.quoteBaseFeeMinor(), draft.quotePerKmFeeMinor(),
                    draft.urgeCooldownMinutes(), draft.operations(),
                    draft.changeReason(), draft.createdBy(), approver, draft.checksum(), draft.createdAt(),
                    scheduled ? null : now, draft.rowVersion() + 1);
            Invariant.check(configs.compareAndSet(publishedRow, draft.rowVersion()),
                    ErrorCode.CONFLICT, "配置草稿已被并发修改，请重试");
            return viewOf(publishedRow);
        });
    }

    /**
     * 回滚：以 {@code toVersion} 历史行的 payload 立即发布新版本（version = max+1），不改写旧行。
     * toVersion 不是当前发布版本时同样成立——允许"跳回任意历史版本"。回滚是补救动作，恒立即生效，
     * 同时撤销待生效行（新版本覆盖一切活行）。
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
            payload.validateFeeBounds();
            payload.toPolicy(1);
            int nextVersion = configs.maxPublishedVersion(tenantId) + 1;
            Instant now = time.now();
            // 回滚是补救动作：新版本立即覆盖一切活行；history 流里重遇目标行时跳过（旧行不改写）。
            supersedeLive(tenantId, row -> row.id().equals(target.id()));
            // 回滚行是"新身份、旧 payload"：change_reason 记录回滚语义，approvedBy 是本次回滚者。
            ConfigRow rolled = new ConfigRow(PublicId.random(), tenantId, nextVersion, ConfigStatus.PUBLISHED,
                    target.pickupEvidenceReq(), target.pickupEvidenceMin(), target.pickupEvidenceMax(),
                    target.deliveryEvidenceReq(), target.deliveryEvidenceMin(), target.deliveryEvidenceMax(),
                    target.phoneVisibleMinutes(), target.autoCompleteHours(), target.receiptCodeMaxAttempts(),
                    target.evidenceRetentionDays(), target.postSaleWindowDays(), target.riskExempt(),
                    target.minFeeMinor(), target.maxFeeMinor(), null,
                    target.quoteBaseFeeMinor(), target.quotePerKmFeeMinor(),
                    target.urgeCooldownMinutes(), target.operations(),
                    requireReason(changeReason), approver, approver, target.checksum(), now, now, 1L);
            Invariant.check(configs.insert(rolled), ErrorCode.CONFLICT, "回滚版本落库冲突，请重试");
            return viewOf(rolled);
        });
    }

    /**
     * 到期切换（调度 worker 每轮调用）：把 effective_at 已到的 SCHEDULED 行逐条推进为 PUBLISHED，
     * 当前 PUBLISHED 行退位。两条 CAS 在同一工作单元；CAS 落败（并发立即发布已把本行退位）按
     * "条件已不满足"干净跳过，不重试不报错——与超时分发器的 CAS 纪律一致。
     *
     * @return 本轮实际切换的版本数（观测与单测断言用）。
     */
    public int activateDueConfigs(Instant now) {
        List<ConfigRow> due = configs.findDueScheduled(now);
        int switched = 0;
        for (ConfigRow scheduled : due) {
            try {
                switched += unitOfWork.inTransaction(() -> {
                    // 先退位当前 PUBLISHED（如有——定时发布后可能有新的立即发布补位）。
                    configs.findByStatus(scheduled.tenantId(), ConfigStatus.PUBLISHED).forEach(published -> {
                        ConfigRow superseded = withStatus(published, ConfigStatus.SUPERSEDED,
                                published.publishedAt(), published.rowVersion() + 1);
                        Invariant.check(configs.compareAndSet(superseded, published.rowVersion()),
                                ErrorCode.CONFLICT, "有并发发布正在进行，请重试");
                    });
                    ConfigRow activated = withStatus(scheduled, ConfigStatus.PUBLISHED, now,
                            scheduled.rowVersion() + 1);
                    Invariant.check(configs.compareAndSet(activated, scheduled.rowVersion()),
                            ErrorCode.CONFLICT, "待生效行已被并发发布接管");
                    return 1;
                });
            } catch (V2Exception raced) {
                // CAS 落败 = 并发立即发布已接管本行（整行事务已回滚，无半态）：
                // 按"条件已不满足"干净跳过，下一轮自然扫不到——单行失败不拖累同批其它行。
            }
        }
        return switched;
    }

    /** 撤销待生效行：SCHEDULED → SUPERSEDED（当前 PUBLISHED 不受影响）。返回是否撤销成功。 */
    public boolean cancelScheduled(long tenantId, PublicId rowId, PublicId approver) {
        Objects.requireNonNull(approver, "approver");
        return unitOfWork.inTransaction(() -> configs.find(tenantId, rowId)
                .filter(row -> row.status() == ConfigStatus.SCHEDULED)
                .map(row -> {
                    ConfigRow cancelled = withStatus(row, ConfigStatus.SUPERSEDED, row.publishedAt(),
                            row.rowVersion() + 1);
                    return configs.compareAndSet(cancelled, row.rowVersion());
                })
                .orElse(false));
    }

    // ------------------------------------------------------------------ 读用例

    public Optional<ConfigView> published(long tenantId) {
        return configs.findPublished(tenantId).map(this::viewOf);
    }

    /** 当前发布行对应的履约策略（placeOrder 冻结快照的来源）；无发布行回 empty（调用方用内置缺省）。 */
    public Optional<ErrandFulfillmentPolicy> publishedPolicy(long tenantId) {
        return configs.findPublished(tenantId).map(row -> payloadOf(row).toPolicy(row.version()));
    }

    /** 当前发布行的费用区间（下单闸门来源）；与 {@link #publishedPolicy} 同源同行。 */
    public Optional<FeeBounds> publishedFeeBounds(long tenantId) {
        return configs.findPublished(tenantId)
                .map(row -> new FeeBounds(row.minFeeMinor(), row.maxFeeMinor()));
    }

    /** 当前发布行的催单冷却窗（分钟；0 = 禁用催单）；与 {@link #publishedPolicy} 同源同行。 */
    public Optional<Integer> publishedUrgeCooldown(long tenantId) {
        return configs.findPublished(tenantId).map(row -> row.urgeCooldownMinutes());
    }

    /**
     * 当前发布行的运营参数（V147）：动作时闸门（配额/距离/收货码/定位/催单次数/价值声明上限）读这里。
     * 无发布行回内置缺省（= V147 之前的硬编码口径），闸门读不到配置时行为不变、不额外拒绝——
     * "未发布不能发单"是下单入口的事，不在这里重复裁决。
     */
    public ErrandOperationSettings operationsOf(long tenantId) {
        return configs.findPublished(tenantId).map(ConfigRow::operations).orElse(ErrandOperationSettings.DEFAULTS);
    }

    /**
     * 悬赏建议价视图（契约 {@code ErrandQuoteView} 逐字段对应）。
     *
     * <p>{@code etaMinutes} 是发布页时效预估（V1 公式：接单取件 10 分钟 + 校园骑行 200 米/分钟
     * + 交付缓冲 5 分钟，向上取整到 5 分钟档）。纯展示引导、不进任何承诺/赔付口径，
     * 因此不走配置中心（策略参数进配置的铁律只约束影响资金与履约行为的值）。
     */
    public record QuoteView(long suggestedFeeMinor, long minFeeMinor, long maxFeeMinor,
                            int distanceKmBilled, String formulaVersion, int etaMinutes,
                            long itemValueCeilingMinor) {
    }

    /**
     * 悬赏建议价（V100）：按当前发布行的静态系数公式给出参考价，结果已夹在费用区间内。
     * 仅引导，不下单闸门；无发布行回 empty（调用方 503 fail-closed，与 placeOrder 同口径）。
     */
    public Optional<QuoteView> quote(long tenantId, int distanceMeters) {
        return configs.findPublished(tenantId).map(row -> {
            ConfigPayload payload = payloadOf(row);
            FeeBounds bounds = new FeeBounds(row.minFeeMinor(), row.maxFeeMinor());
            int billedKm = Math.max(1, (int) Math.ceil(distanceMeters / 1000.0));
            // 时效预估 V1：接单+取件 10min + 骑行 distance/200 m/min + 交付 5min，5 分钟档向上取整
            int rawMinutes = 10 + (int) Math.ceil(distanceMeters / 200.0) + 5;
            int etaMinutes = (int) Math.ceil(rawMinutes / 5.0) * 5;
            return new QuoteView(payload.suggestedFeeMinor(billedKm, bounds),
                    bounds.minFeeMinor(), bounds.maxFeeMinor(), billedKm,
                    ConfigPayload.QUOTE_FORMULA_VERSION, etaMinutes, row.operations().itemValueCeilingMinor());
        });
    }

    public Optional<QuoteView> quote(com.feige.v2.contracts.tenant.ActiveTenant actor, int distanceMeters) {
        Objects.requireNonNull(actor, "actor");
        if (actionDecisions != null) actionDecisions.require(actor, null, null,
                com.feige.v2.contracts.access.BusinessAction.ERRAND_QUOTE);
        return quote(actor.tenantId(), distanceMeters);
    }

    public List<ConfigView> drafts(long tenantId) {
        return configs.findByStatus(tenantId, ConfigStatus.DRAFT).stream().map(this::viewOf).toList();
    }

    /** 待生效行（每租户至多一条；SCHEDULED 行占用版本号）。 */
    public List<ConfigView> scheduled(long tenantId) {
        return configs.findByStatus(tenantId, ConfigStatus.SCHEDULED).stream().map(this::viewOf).toList();
    }

    public List<ConfigView> history(long tenantId) {
        return configs.history(tenantId, 50).stream().map(this::viewOf).toList();
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 把全部"活行"（PUBLISHED + SCHEDULED）退位 SUPERSEDED，{@code keep} 命中的行跳过
     * （回滚路径在 history 流里重遇目标行时用）。立即发布/回滚共用：新版本覆盖一切活行。
     */
    private void supersedeLive(long tenantId, java.util.function.Predicate<ConfigRow> keep) {
        for (ConfigStatus live : List.of(ConfigStatus.PUBLISHED, ConfigStatus.SCHEDULED)) {
            configs.findByStatus(tenantId, live).forEach(row -> {
                if (keep.test(row)) {
                    return;
                }
                ConfigRow superseded = withStatus(row, ConfigStatus.SUPERSEDED,
                        row.publishedAt(), row.rowVersion() + 1);
                Invariant.check(configs.compareAndSet(superseded, row.rowVersion()),
                        ErrorCode.CONFLICT, "有并发发布正在进行，请重试");
            });
        }
    }

    /** 行副本：仅状态/发布时刻/行版本变化，payload 与审计身份原样保留（CAS 语义要求逐字段一致）。 */
    private static ConfigRow withStatus(ConfigRow src, ConfigStatus status, Instant publishedAt,
                                        long rowVersion) {
        return new ConfigRow(src.id(), src.tenantId(), src.version(), status,
                src.pickupEvidenceReq(), src.pickupEvidenceMin(), src.pickupEvidenceMax(),
                src.deliveryEvidenceReq(), src.deliveryEvidenceMin(), src.deliveryEvidenceMax(),
                src.phoneVisibleMinutes(), src.autoCompleteHours(), src.receiptCodeMaxAttempts(),
                src.evidenceRetentionDays(), src.postSaleWindowDays(), src.riskExempt(),
                src.minFeeMinor(), src.maxFeeMinor(), src.effectiveAt(),
                src.quoteBaseFeeMinor(), src.quotePerKmFeeMinor(),
                src.urgeCooldownMinutes(), src.operations(),
                src.changeReason(), src.createdBy(), src.approvedBy(), src.checksum(),
                src.createdAt(), publishedAt, rowVersion);
    }

    private static ConfigPayload payloadOf(ConfigRow row) {
        return new ConfigPayload(row.pickupEvidenceReq(), row.pickupEvidenceMin(), row.pickupEvidenceMax(),
                row.deliveryEvidenceReq(), row.deliveryEvidenceMin(), row.deliveryEvidenceMax(),
                row.phoneVisibleMinutes(), row.autoCompleteHours(), row.receiptCodeMaxAttempts(),
                row.evidenceRetentionDays(), row.postSaleWindowDays(), row.riskExempt(),
                row.minFeeMinor(), row.maxFeeMinor(),
                row.quoteBaseFeeMinor(), row.quotePerKmFeeMinor(),
                row.urgeCooldownMinutes(), row.operations());
    }

    private ConfigView viewOf(ConfigRow row) {
        return new ConfigView(row.id(), row.version(), row.status(), payloadOf(row), row.changeReason(),
                row.createdBy(), row.approvedBy(), row.checksum(), row.createdAt(), row.publishedAt(),
                row.effectiveAt());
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
