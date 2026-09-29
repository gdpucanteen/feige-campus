package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.feige.v2.commerce.application.ErrandCampusZoneService;
import com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台校园服务区域（6.1）：本校区域的配置面（列表/新建/更新）。
 *
 * <p>租户口径与跑腿工作台一致：<b>一律 {@code actor.tenantId()}</b>，请求体/查询串里的
 * campusId 只是"本校哪一个校区"的行内事实，不是租户谓词。学生/骑手没有本控制器——
 * 用户端只有 {@code ErrandCampusZoneService#zoneSummaryFor} 的判据结果。
 * 出参没有枚举格（serviceable 是布尔、分钟是整数），行标识原样下发；写操作要求
 * Idempotency-Key（与管理端跑腿写操作同一约定）。
 */
@RestController
@RequestMapping("/api/v2/admin/errand/zones")
public class V2AdminErrandZoneController {

    private static final int MAX_PAGE_SIZE = 100;

    private final ErrandCampusZoneService zones;

    public V2AdminErrandZoneController(ErrandCampusZoneService zones) {
        this.zones = Objects.requireNonNull(zones, "zones");
    }

    /** 区域列表：campusId?/cursor?/limit，按（校园, ID）keyset 翻页。 */
    @GetMapping
    public ErrandZonePage listErrandCampusZones(@RequestParam(required = false) String campusId,
                                                      @RequestParam(required = false) String cursor,
                                                      @RequestParam(defaultValue = "20") int limit,
                                                      HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requirePageSize(limit);
        CursorPage<ZoneRow> page = zones.list(admin.tenantId(), optionalId(campusId), requireCursor(cursor),
                limit);
        return new ErrandZonePage(page.items().stream().map(V2AdminErrandZoneController::rowOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 新建区域：同校同名冲突 409（UNIQUE 兜底并发创建）。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ErrandZoneRow createErrandCampusZone(@RequestBody @Valid ErrandZoneUpsertRequest body,
                                                      HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotencyKey(request);
        ZoneRow row = zones.upsert(admin.tenantId(), null, body.campusId(), body.name(), body.openMinute(),
                body.closeMinute(), Boolean.TRUE.equals(body.serviceable()), admin.actorId());
        return rowOf(row);
    }

    /** 更新区域：row_version CAS，并发改动 409。 */
    @PutMapping("/{id}")
    public ErrandZoneRow updateErrandCampusZone(@PathVariable String id,
                                                      @RequestBody @Valid ErrandZoneUpsertRequest body,
                                                      HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        requireIdempotencyKey(request);
        ZoneRow row = zones.upsert(admin.tenantId(), requireId(id), body.campusId(), body.name(),
                body.openMinute(), body.closeMinute(), Boolean.TRUE.equals(body.serviceable()),
                admin.actorId());
        return rowOf(row);
    }

    // ------------------------------------------------------------------ 契约形状（请求）

    /** serviceable 缺省视为 true（新区域默认参与判据）；campusId 与订单校园同一标识（UUIDv7）。 */
    public record ErrandZoneUpsertRequest(@NotNull PublicId campusId,
                                                @NotBlank @Size(max = 64) String name,
                                                @NotNull @Min(0) @Max(1439) Integer openMinute,
                                                @NotNull @Min(0) @Max(1439) Integer closeMinute,
                                                Boolean serviceable) {
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /** 契约 {@code ErrandCampusZonePage}。 */
    public record ErrandZonePage(List<ErrandZoneRow> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code ErrandCampusZoneRow}：标识为原始标量，serviceable 布尔、分钟整数（无枚举格）。 */
    public record ErrandZoneRow(UUID id, UUID campusId, String name, int openMinute, int closeMinute,
                                      boolean serviceable, UUID createdBy, String tenantId, Instant createdAt,
                                      Instant updatedAt, long version) {
    }

    // ------------------------------------------------------------------ 映射

    private static ErrandZoneRow rowOf(ZoneRow row) {
        return new ErrandZoneRow(row.id().uuid(), row.campusId().uuid(), row.name(), row.openMinute(),
                row.closeMinute(), row.serviceable(), row.createdBy().uuid(),
                com.feige.v2.web.rest.V2Wire.tenant(row.tenantId()), row.createdAt(), row.updatedAt(),
                row.rowVersion());
    }

    // ------------------------------------------------------------------ 私有

    private static void requirePageSize(int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须落在 1~" + MAX_PAGE_SIZE + "，收到 " + limit);
        }
    }

    /** 可选 UUIDv7 参数：空白按"未筛选"处理，域外 400。 */
    private static PublicId optionalId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("campusId 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static String requireCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        int separator = raw.indexOf('|');
        if (separator <= 0 || !PublicId.isValid(raw.substring(separator + 1))
                || !PublicId.isValid(raw.substring(0, separator))) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的服务区域游标");
        }
        return raw;
    }

    private static void requireIdempotencyKey(HttpServletRequest request) {
        if (com.feige.v2.web.security.V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("管理端跑腿写操作必须携带 Idempotency-Key 头");
        }
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
