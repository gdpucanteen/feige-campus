package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.WeightPriceTier;
import com.feige.v2.commerce.port.SecondhandErrandPricingRepository;
import com.feige.v2.commerce.port.SecondhandErrandPricingRepository.Stored;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 二手闲置跑腿计价服务（V164）：后台配价目表 + 下单取价，两件事只有这一个入口。
 *
 * <p>为什么价目表与"谁承担"放在一起：它们是同一个决策（"这一单跑腿收多少钱、由谁出"），
 * 分成两个服务会让发单链路各问一次，然后出现"按卖家承担取价、却按买家承担校验"的错位。
 *
 * <p>取价口径只有 {@link #resolveFee(long, int)} 一处：超重返回空（由调用方转人工/拒绝），
 * 没填重量也返回空（由调用方按"默认重量档 + 提示"处理）——不在这里替用户猜。
 */
public final class SecondhandErrandPricingService {

    /** 卖家没填重量时，用于展示"预估多少钱"的默认重量：取第 2 档上限（3kg）。 */
    public static final int DEFAULT_ESTIMATE_WEIGHT_GRAMS = 3_000;

    private final SecondhandErrandPricingRepository repository;
    private final TimeProvider time;

    public SecondhandErrandPricingService(SecondhandErrandPricingRepository repository, TimeProvider time) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 当前生效的计价规则（下单取价与后台读共用，保证只有一份默认值口径）。 */
    public SecondhandErrandPricing current(long tenantId) {
        return snapshot(tenantId).pricing();
    }

    /** 原子读取本校规则与 revision，金额计算和责任方默认值必须使用同一个快照。 */
    public PricingSnapshot snapshot(long tenantId) {
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_CONTEXT_MISSING.of("读取二手跑腿价目表缺少租户归属");
        }
        return repository.find(tenantId)
                .map(row -> new PricingSnapshot(tenantId, row.pricing(), Math.max(0, row.revision())))
                .orElseGet(() -> new PricingSnapshot(tenantId, SecondhandErrandPricing.DEFAULTS, 0));
    }

    /** 后台读：带上"第几次改、谁改的"，revision=0 表示"还是缺省值"。 */
    public View view(long tenantId) {
        Optional<Stored> stored = repository.find(tenantId);
        return stored.map(row -> new View(row.pricing(), row.revision() < 0 ? 0 : row.revision(),
                        row.updatedAt(), row.updatedBy()))
                .orElseGet(() -> new View(SecondhandErrandPricing.DEFAULTS, 0, null, null));
    }

    /** 后台保存：档位序号归一化成 1..N，revision = 上一条 + 1，返回保存后的视图供控制器写审计与回显。 */
    public View update(long tenantId, SecondhandErrandPricing next, PublicId actorId) {
        Objects.requireNonNull(next, "next");
        Objects.requireNonNull(actorId, "actorId");
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_CONTEXT_MISSING.of("保存跑腿重量价目表缺少租户归属");
        }
        SecondhandErrandPricing normalized = next.renumbered();
        // 空档位 + 开启 = 变相关闭，这里在落库前就拦住：否则后台保存成功、下单却一直"取不到价"。
        if (normalized.enabled() && normalized.tiers().isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("启用重量计价时必须至少配置一个档位");
        }
        Optional<Stored> current = repository.find(tenantId);
        int nextRevision = current.map(row -> Math.max(row.revision(), 0) + 1).orElse(1);
        Instant now = time.now();
        repository.upsert(tenantId, new Stored(normalized, nextRevision, now, actorId));
        return new View(normalized, nextRevision, now, actorId);
    }

    /** 带 expectedRevision 的原子保存；失败必须拒绝，不能降级为无版本覆盖。 */
    public View update(long tenantId, SecondhandErrandPricing next, PublicId actorId, long expectedRevision) {
        Objects.requireNonNull(next, "next");
        SecondhandErrandPricing normalized = next.renumbered();
        if (normalized.enabled() && normalized.tiers().isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("启用重量计价时必须至少配置一个档位");
        }
        int nextRevision = Math.toIntExact(expectedRevision) + 1;
        Instant now = time.now();
        if (!repository.upsertVersioned(tenantId, new Stored(normalized, nextRevision, now, actorId), expectedRevision)) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("二手价目表已被并发修改，请刷新后重试");
        }
        return new View(normalized, nextRevision, now, actorId);
    }

    /** 下单取价（<b>唯一取价口径</b>）。
     *
     * @param weightGrams 卖家填的重量（克）；{@code <= 0} 表示没填
     * @return 命中档位时返回该档费用；没填或超重返回空，交由调用方决定"默认档提示"还是"转人工"
     */
    public Optional<PricedFee> resolveFee(long tenantId, int weightGrams) {
        return resolveFee(snapshot(tenantId), weightGrams);
    }

    /** 按已读配置快照取价，避免默认承担方和金额在并发改价时来自不同 revision。 */
    public Optional<PricedFee> resolveFee(PricingSnapshot snapshot, int weightGrams) {
        Objects.requireNonNull(snapshot, "snapshot");
        SecondhandErrandPricing pricing = snapshot.pricing();
        pricing.requireEnabled();
        if (weightGrams <= 0) {
            return pricing.resolveTier(DEFAULT_ESTIMATE_WEIGHT_GRAMS)
                    .map(tier -> new PricedFee(tier.fee(), tier, weightGrams, true, snapshot.revision()));
        }
        return pricing.resolveTier(weightGrams)
                .map(tier -> new PricedFee(tier.fee(), tier, weightGrams, false, snapshot.revision()));
    }

    /**
     * 取价并保证一定拿到钱：超出后台配置的最重档时如实拒绝（不兜最贵档、也没有额外的"转人工"开关）。
     *
     * <p>运营把价目表配到哪一段就服务到哪一段；超出的提示固定指向人工报价，改价目表即可放开。
     */
    public PricedFee resolveFeeOrThrow(long tenantId, int weightGrams) {
        PricingSnapshot snapshot = snapshot(tenantId);
        return resolveFee(snapshot, weightGrams).orElseThrow(() -> ErrorCode.VALIDATION_FAILED.of(
                "物品超过后台配置的最重档（" + snapshot.pricing().heaviestGrams() / 1000.0
                        + "kg），暂不能叫跑腿，请联系客服人工报价"));
    }

    /** 一次取价所使用的学校规则与配置版本；revision 0 表示使用内置缺省配置。 */
    public record PricingSnapshot(long tenantId, SecondhandErrandPricing pricing, int revision) {

        public PricingSnapshot {
            if (tenantId <= 0) throw new IllegalArgumentException("tenantId must be positive");
            Objects.requireNonNull(pricing, "pricing");
            if (revision < 0) throw new IllegalArgumentException("revision must be non-negative");
        }
    }

    /**
     * 取价结果。
     *
     * @param fee               本趟跑腿费（分，佣金已含在价内）
     * @param tier              命中的档位（用于订单快照与后台对账）
     * @param requestedGrams    请求时的重量（0 = 没填）
     * @param defaultedWeight   是否是"没填重量、按默认重量估的价"（UI 必须提示用户）
     * @param revision          本次取价使用的后台价目 revision；0 表示内置缺省配置
     */
    public record PricedFee(Money fee, WeightPriceTier tier, int requestedGrams, boolean defaultedWeight,
                            int revision) {

        public PricedFee {
            Objects.requireNonNull(fee, "fee");
            Objects.requireNonNull(tier, "tier");
            if (revision < 0) throw new IllegalArgumentException("revision must be non-negative");
        }
    }

    /** 后台视图（{@code revision = 0} + 空 updatedBy = 从未配置、当前是缺省值）。 */
    public record View(SecondhandErrandPricing pricing, int revision, Instant updatedAt, PublicId updatedBy) {
    }
}
