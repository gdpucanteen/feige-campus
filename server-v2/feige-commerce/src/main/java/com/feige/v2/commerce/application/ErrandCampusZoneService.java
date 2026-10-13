package com.feige.v2.commerce.application;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.ErrandCampusZoneRepository;
import com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow;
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
 * <p>时间轴：开放分钟按 UTC 当日分钟判定，与 {@code RiderServiceDay} / 可服务时段窗口同一条
 * 时间轴——系统目前没有学校时区事实，任何"本地日"都是猜；换真时区必须两处一起换。
 *
 * <p>学生/骑手不可见写入口：{@code upsert/list} 只由管理端调用；用户端只有
 * {@link #zoneSummaryFor}（是否配置/此刻是否开放），拿不到区域行全量。
 */
public class ErrandCampusZoneService {

    private final ErrandCampusZoneRepository zones;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public ErrandCampusZoneService(ErrandCampusZoneRepository zones, TimeProvider time, UnitOfWork unitOfWork) {
        this.zones = Objects.requireNonNull(zones, "zones");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /** 校园服务范围摘要：用户端/管理端共用（不携带区域行全量，只有判据结果）。 */
    public record CampusZoneSummary(PublicId campusId, boolean configured, boolean serviceableNow,
                                    int openZoneCount) {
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
        boolean open = rows.stream().filter(ZoneRow::serviceable)
                .anyMatch(row -> row.coversMinuteOfDay(localTimeOf(at)));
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
        List<ZoneRow> open = rows.stream().filter(ZoneRow::serviceable)
                .filter(row -> row.coversMinuteOfDay(localTimeOf(time.now()))).toList();
        return new CampusZoneSummary(campusId, true, !open.isEmpty(), open.size());
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 当日时刻（UTC 口径，见类注释）：与骑手可服务时段同一条时间轴，
     * 跨零点窗口比较的两侧都用这一把尺。
     */
    static LocalTime localTimeOf(Instant at) {
        return at.atOffset(ZoneOffset.UTC).toLocalTime();
    }
}
