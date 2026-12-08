package com.feige.v2.commerce.application;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.ErrandCampusZoneRepository;
import com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository.PolicyAudit;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository.PolicyRow;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 校园服务区域（6.1）：管理端配置 + 接单/履约的"当前时段在不在服务范围"闸。
 *
 * <p>判据（{@link #assertServiceableAt}）：该 campus 至少有一条 {@code serviceable=1} 的区域，
 * 且时刻的当日分钟落在<b>任一</b>开放时段内（{@code open<=close} 半开区间
 * {@code [open, close)}；{@code open>close} 跨零点为 {@code [open,1439] ∪ [0,close)}）。
 * <b>校园一条区域都没配置 = 不限制</b>——这是向后兼容口径：存量校园没有区域行，
 * 接单闸不能把全量订单打死；"配置了但全部停用"是真事实，闸要拦。
 *
 * <p>开放分钟按本校跑腿策略中的 IANA 时区判定。迁移前缺失策略等价于 UTC，保留既有行为；
 * 骑手配额日界 {@code RiderServiceDay} 仍使用既有 UTC 口径，本策略只改变区域营业时段。
 *
 * <p>学生/骑手不可见写入口：{@code upsert/list} 只由管理端调用；用户端只有
 * {@link #zoneSummaryFor}（是否配置/此刻是否开放），拿不到区域行全量。
 */
public class ErrandCampusZoneService {

    private static final int MAX_TIME_ZONE_PREVIEW_ZONES = 1000;

    private final ErrandCampusZoneRepository zones;
    private final ErrandCampusPolicyRepository policies;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public ErrandCampusZoneService(ErrandCampusZoneRepository zones, TimeProvider time, UnitOfWork unitOfWork) {
        this(zones, null, time, unitOfWork);
    }

    public ErrandCampusZoneService(ErrandCampusZoneRepository zones, ErrandCampusPolicyRepository policies,
                                   TimeProvider time, UnitOfWork unitOfWork) {
        this.zones = Objects.requireNonNull(zones, "zones");
        this.policies = policies;
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /** 校园服务范围摘要：用户端/管理端共用（不携带区域行全量，只有判据结果）。 */
    public record CampusZoneSummary(PublicId campusId, boolean configured, boolean serviceableNow,
                                    int openZoneCount) {
    }

    public record CampusPolicyView(boolean publishEnabled, boolean acceptEnabled, String timeZoneId,
                                   long version, Instant updatedAt, String changeReason) {
    }

    public record CampusPolicyChange(boolean publishEnabled, boolean acceptEnabled, String timeZoneId,
                                     long expectedVersion, String reason, String timeZonePreviewChecksum) {
    }

    public record ZoneTimePreview(PublicId id, PublicId campusId, String name, int openMinute,
                                  int closeMinute, String beforeInterpretation, String afterInterpretation,
                                  boolean serviceable, long version) {
    }

    public record TimeZoneMigrationPreview(String currentTimeZoneId, String targetTimeZoneId,
                                           long policyVersion, int zoneCount, String checksum,
                                           List<ZoneTimePreview> zones, String semantics) {
        public TimeZoneMigrationPreview {
            zones = List.copyOf(zones);
        }
    }

    // ------------------------------------------------------------------ 管理端配置

    /**
     * 新建或更新一条区域：{@code zoneId=null} 即创建（同校同名冲突 → CONFLICT，UNIQUE 兜底并发）；
     * 给 {@code zoneId} 即按 {@code row_version} CAS 更新。返回落库后的行。
     */
    public ZoneRow upsert(long tenantId, PublicId zoneId, PublicId campusId, String name, int openMinute,
                          int closeMinute, boolean serviceable, PublicId operator) {
        Objects.requireNonNull(operator, "operator");
        Objects.requireNonNull(campusId, "campusId");
        return unitOfWork.inTransaction(() -> {
            if (policies != null) policies.lockScope(tenantId);
            Instant now = time.now();
            if (zoneId == null) {
                ZoneRow row = new ZoneRow(PublicId.random(), tenantId, campusId, name, openMinute, closeMinute,
                        serviceable, operator, now, now, 1L);
                if (!zones.insert(row)) {
                    // 并发同名创建输家：唯一键已裁决。
                    throw ErrorCode.CONFLICT.of("该校园已存在同名区域: " + name.trim());
                }
                return row;
            }
            ZoneRow current = zones.find(tenantId, zoneId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("服务区域不存在: " + zoneId));
            ZoneRow next = new ZoneRow(current.id(), tenantId, current.campusId(), name, openMinute, closeMinute,
                    serviceable, current.createdBy(), current.createdAt(), now, current.rowVersion() + 1);
            Invariant.check(zones.compareAndSet(next, current.rowVersion()), ErrorCode.CONFLICT,
                    "服务区域已被并发修改，请重试");
            return next;
        });
    }

    /** 管理端区域列表：{@code campusId=null} = 本租户全部校园，keyset 翻页。 */
    public CursorPage<ZoneRow> list(long tenantId, PublicId campusId, String cursor, int limit) {
        return zones.page(tenantId, campusId, cursor, limit);
    }

    public Optional<ZoneRow> find(long tenantId, PublicId zoneId) {
        return zones.find(tenantId, zoneId);
    }

    /** 读取可信租户自己的策略。迁移前缺行即兼容地返回"启用 + UTC"，并以版本 0 表示尚未保存。 */
    public CampusPolicyView schoolPolicy(long tenantId) {
        return policies == null ? defaults() : policies.find(tenantId)
                .map(row -> new CampusPolicyView(row.publishEnabled(), row.acceptEnabled(),
                        row.timeZone().getId(), row.version(), row.updatedAt(), row.changeReason()))
                .orElseGet(ErrandCampusZoneService::defaults);
    }

    /** 时区迁移预览：记录分钟值保持不变，只显示从 UTC 解释切换到目标本地墙上时间的完整影响清单。 */
    public TimeZoneMigrationPreview previewTimeZoneChange(long tenantId, String targetTimeZoneId) {
        ZoneId target = requireIanaTimeZone(targetTimeZoneId);
        CampusPolicyView current = schoolPolicy(tenantId);
        List<ZoneTimePreview> rows = zones.findAllByTenant(tenantId, MAX_TIME_ZONE_PREVIEW_ZONES + 1).stream()
                .map(row -> new ZoneTimePreview(row.id(), row.campusId(), row.name(), row.openMinute(),
                        row.closeMinute(), windowText(current.timeZoneId(), row.openMinute(), row.closeMinute()),
                        windowText(target.getId(), row.openMinute(), row.closeMinute()), row.serviceable(),
                        row.rowVersion()))
                .toList();
        Invariant.check(rows.size() <= MAX_TIME_ZONE_PREVIEW_ZONES, ErrorCode.VALIDATION_FAILED,
                "区域数量超过时区预览上限，已阻止本次安全时区切换；请联系平台支持协助制定完整核查方案");
        String checksum = previewChecksum(tenantId, current.version(), current.timeZoneId(), target.getId(), rows);
        return new TimeZoneMigrationPreview(current.timeZoneId(), target.getId(), current.version(), rows.size(),
                checksum, rows,
                "区域分钟值保持原样；保存后按目标时区的本地墙上时间解释。跨午夜沿用半开窗口，夏令时缺失时刻没有对应开放瞬间，重复时刻的两个瞬间均适用。骑手配额日界保持 UTC。");
    }

    /** 保存本校新发单/新接单闸与区域营业时区；版本冲突不覆盖并发值，历史策略写入同事务审计。 */
    public CampusPolicyView updateSchoolPolicy(long tenantId, CampusPolicyChange change, PublicId operator) {
        Objects.requireNonNull(change, "change");
        Objects.requireNonNull(operator, "operator");
        ZoneId targetZone = requireIanaTimeZone(change.timeZoneId());
        String reason = change.reason() == null ? "" : change.reason().trim();
        Invariant.check(reason.length() >= 2 && reason.length() <= 500, ErrorCode.VALIDATION_FAILED,
                "调整理由长度必须为 2~500 个字符");
        Invariant.check(policies != null, ErrorCode.CAPABILITY_NOT_CONFIGURED,
                "本校跑腿营业策略存储未配置");
        return unitOfWork.inTransaction(() -> {
            policies.lockScope(tenantId);
            CampusPolicyView before = schoolPolicy(tenantId);
            Invariant.check(before.version() == change.expectedVersion(), ErrorCode.CONFLICT,
                    "本校跑腿策略已被并发修改，请刷新后重试");
            if (!before.timeZoneId().equals(targetZone.getId())) {
                TimeZoneMigrationPreview preview = previewTimeZoneChange(tenantId, targetZone.getId());
                Invariant.check(change.timeZonePreviewChecksum() != null
                                && MessageDigest.isEqual(preview.checksum().getBytes(StandardCharsets.US_ASCII),
                                change.timeZonePreviewChecksum().getBytes(StandardCharsets.US_ASCII)),
                        ErrorCode.CONFLICT, "区域已变化或时区预览已过期，请重新预览后确认");
            }
            Instant now = time.now();
            PolicyRow next = new PolicyRow(tenantId, change.publishEnabled(), change.acceptEnabled(), targetZone,
                    before.version() + 1, operator, now, reason);
            PolicyAudit audit = new PolicyAudit(PublicId.random(), tenantId, next.version(),
                    before.publishEnabled(), next.publishEnabled(), before.acceptEnabled(), next.acceptEnabled(),
                    ZoneId.of(before.timeZoneId()), targetZone, reason, operator, now);
            Invariant.check(policies.save(next, before.version(), audit), ErrorCode.CONFLICT,
                    "本校跑腿策略已被并发修改，请刷新后重试");
            return new CampusPolicyView(next.publishEnabled(), next.acceptEnabled(), next.timeZone().getId(),
                    next.version(), next.updatedAt(), next.changeReason());
        });
    }

    public void assertSchoolPublishingEnabled(long tenantId) {
        Invariant.check(schoolPolicy(tenantId).publishEnabled(), ErrorCode.CONFLICT,
                "本校已暂停新发跑腿单，请联系本校运营或稍后重试");
    }

    public void assertSchoolAcceptingEnabled(long tenantId) {
        Invariant.check(schoolPolicy(tenantId).acceptEnabled(), ErrorCode.CONFLICT,
                "本校已暂停新接跑腿单，请联系本校运营或稍后重试");
    }

    // ------------------------------------------------------------------ 服务范围闸（6.1 核心）

    /**
     * 接单/履约的服务范围闸：不满足即 {@code VALIDATION_FAILED("当前时段不在校园服务范围内")}。
     * 无任何区域配置的校园直接放行（向后兼容），配置了但全停用或时刻不在时段内才拦。
     */
    public void assertServiceableAt(long tenantId, PublicId campusId, Instant at) {
        List<ZoneRow> rows = zones.findByCampus(tenantId, campusId);
        if (rows.isEmpty()) {
            return;
        }
        LocalTime localTime = localTimeOf(at, timeZoneFor(tenantId));
        boolean open = rows.stream().filter(ZoneRow::serviceable)
                .anyMatch(row -> row.coversMinuteOfDay(localTime));
        Invariant.check(open, ErrorCode.VALIDATION_FAILED, "当前时段不在校园服务范围内");
    }

    /**
     * 本租户是否存在指定名字的区域行（P3-29：骑手 {@code allowed_zone} 写入前的存在性校验）。
     *
     * <p>为什么必须在写入侧校验：区域名写错一个字的后果是骑手<b>永远接不了任何一单</b>
     * （判定要求订单校园有一条同名开放区域），而页面只显示"区域不含本单校园"——
     * 这正是审计里"无法自证的故障"的原型。校验放在这里而不是接单闸里：接单闸要 fail-closed
     * （宁可错拦不能错放），写入侧要 fail-fast（错别字当场 400）。
     *
     * <p>不要求"该名字在骑手所在校园也存在"：骑手档案没有校园列，同一租户下任一校园配置了
     * 该名字即算合法——跨校园的同名区域（如各校都有"东区"）是常见运营形态。
     */
    public boolean zoneNameExists(long tenantId, String name) {
        Invariant.check(name != null && !name.isBlank(), ErrorCode.VALIDATION_FAILED, "区域名必填");
        return zones.existsByName(tenantId, name.trim());
    }

    /** 校园摘要（用户端/管理端共用）：有没有配置、此刻是否可服务、开放区域条数。 */
    public CampusZoneSummary zoneSummaryFor(long tenantId, PublicId campusId) {
        List<ZoneRow> rows = zones.findByCampus(tenantId, campusId);
        if (rows.isEmpty()) {
            return new CampusZoneSummary(campusId, false, true, 0);
        }
        LocalTime localTime = localTimeOf(time.now(), timeZoneFor(tenantId));
        List<ZoneRow> open = rows.stream().filter(ZoneRow::serviceable)
                .filter(row -> row.coversMinuteOfDay(localTime)).toList();
        return new CampusZoneSummary(campusId, true, !open.isEmpty(), open.size());
    }

    // ------------------------------------------------------------------ 内部

    private ZoneId timeZoneFor(long tenantId) {
        return policies == null ? ZoneId.of("UTC") : policies.find(tenantId)
                .map(PolicyRow::timeZone).orElse(ZoneId.of("UTC"));
    }

    private static CampusPolicyView defaults() {
        return new CampusPolicyView(true, true, "UTC", 0L, null, null);
    }

    private static ZoneId requireIanaTimeZone(String value) {
        Invariant.check(value != null && ("UTC".equals(value) || ZoneId.getAvailableZoneIds().contains(value)),
                ErrorCode.VALIDATION_FAILED, "时区必须是有效的 IANA ZoneId");
        return ZoneId.of(value);
    }

    private static String previewChecksum(long tenantId, long policyVersion, String currentZone, String targetZone,
                                          List<ZoneTimePreview> rows) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder canonical = new StringBuilder().append(tenantId).append('|').append(policyVersion)
                    .append('|').append(currentZone).append('|').append(targetZone);
            rows.forEach(row -> canonical.append('|').append(row.id()).append(':').append(row.campusId())
                    .append(':').append(row.openMinute()).append(':').append(row.closeMinute())
                    .append(':').append(row.serviceable()).append(':').append(row.version()));
            return HexFormat.of().formatHex(digest.digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the JDK", impossible);
        }
    }

    private static String windowText(String zoneId, int openMinute, int closeMinute) {
        return zoneId + " " + minuteText(openMinute) + " → " + minuteText(closeMinute);
    }

    private static String minuteText(int minute) {
        return String.format(java.util.Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
    }

    static LocalTime localTimeOf(Instant at, ZoneId zoneId) {
        return LocalTime.ofInstant(at, zoneId);
    }
}
