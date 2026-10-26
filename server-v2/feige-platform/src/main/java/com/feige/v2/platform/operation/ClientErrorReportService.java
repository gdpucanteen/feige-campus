package com.feige.v2.platform.operation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.ClientErrorReportRepository;
import com.feige.v2.platform.port.ClientErrorReportRepository.ClientErrorFilter;
import com.feige.v2.platform.port.ClientErrorReportRepository.ClientErrorReport;
import com.feige.v2.platform.port.ClientErrorReportRepository.NewClientErrorReport;

/**
 * 客户端错误上报应用服务（V120）。
 *
 * <p><b>只存不处理</b>：对上报内容不做告警/聚合/通知，写一行即返回。交付层职责收敛为四件事：
 * <ol>
 *   <li>类型白名单 + 长度截断（不信任客户端自报的长度/类型）；</li>
 *   <li>每用户每分钟软限流，超限<b>静默丢弃仍回 202</b>（不向客户端报 429——错误上报通道
 *       自己报错会把客户端拖进"报错的报错"循环）；</li>
 *   <li>用户标识脱敏：库里存原始 PublicId（取证关联），后台只展示哈希前缀；</li>
 *   <li>管理端浏览 + 标记已处理（标记动作写审计）。</li>
 * </ol>
 *
 * <p>限流是进程内软闸（{@link ConcurrentHashMap} 分钟桶）：它的目的是防失控上报打爆写入，
 * 不是强一致配额——多副本时每副本各自计数，实际容忍度 = 阈值 × 副本数，对遥测队列足够。
 */
public final class ClientErrorReportService {

    /** 类型白名单：与 client_error_report.error_type 的 CHECK 约束同源。 */
    private static final Set<String> ALLOWED_TYPES =
            Set.of("JS_ERROR", "API_FAILURE", "RENDER_ERROR", "UNHANDLED_REJECTION");

    /** 每用户每分钟最多落库条数；超出静默丢弃。 */
    private static final int PER_USER_PER_MINUTE = 30;

    private static final int MESSAGE_MAX = 1000;
    private static final int STACK_MAX = 2000;
    private static final int PAGE_MAX = 255;

    private final ClientErrorReportRepository repository;
    private final AdminAuditService audit;
    private final TimeProvider time;
    /** actorId value → [当前分钟桶, 已计条数]。软限流，不持久化。 */
    private final Map<String, long[]> rateBuckets = new ConcurrentHashMap<>();

    public ClientErrorReportService(ClientErrorReportRepository repository,
                                    AdminAuditService audit,
                                    TimeProvider time) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.time = Objects.requireNonNull(time, "time");
    }

    /**
     * 接收一条上报。永远不抛业务错（校验失败的脏行直接丢弃，回 202）；
     * 只有租户上下文缺失（未登录）由上层 {@code V2Requests.tenant} 挡掉。
     *
     * @return true=已落库；false=超限静默丢弃（调用方仍回 202）
     */
    public boolean ingest(ActiveTenant tenant, String errorType, String pagePath, String errorMessage,
                          String stackSummary, String networkStatus, long clientTime) {
        if (errorMessage == null || errorMessage.isBlank()) {
            return false;
        }
        String type = errorType == null ? "" : errorType.trim().toUpperCase();
        if (!ALLOWED_TYPES.contains(type)) {
            return false;
        }
        PublicId actorId = tenant.actorId();
        if (!tryAcquire(actorId.value())) {
            return false;
        }
        NewClientErrorReport row = new NewClientErrorReport(
                tenant.tenantId(),
                actorId,
                mask(actorId),
                truncate(pagePath, PAGE_MAX),
                type,
                truncate(errorMessage, MESSAGE_MAX),
                truncate(stackSummary, STACK_MAX),
                truncate(networkStatus, 32),
                clientTime);
        repository.insert(row);
        return true;
    }

    /** 管理端浏览：校级管理员只看本校（tenantId 由服务端给，不信任查询参数）。 */
    public CursorPage<ClientErrorReport> list(ActiveTenant tenant, String errorType, String pagePath,
                                              String status, Instant from, Instant to,
                                              String cursorId, int limit) {
        if (limit < 1 || limit > 100) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~100");
        }
        ClientErrorFilter filter = new ClientErrorFilter(errorType, pagePath, status, from, to, cursorId);
        return repository.list(tenant.tenantId(), filter, limit);
    }

    /** 标记已处理：CAS OPEN→RESOLVED，重复标记幂等；动作写审计；返回标记后的最新行。 */
    public ClientErrorReport resolve(ActiveTenant tenant, PublicId id, String reason, String rawIp, String traceId) {
        boolean changed = repository.markResolved(tenant.tenantId(), id, time.now());
        // 审计仍记一行：即便已是 RESOLVED（重复点击），按钮动作本身留痕（与其它强动作同口径）。
        audit.record(tenant, AdminAuditService.SensitiveAction.CLIENT_ERROR_RESOLVE,
                "client_error_report", null,
                reason == null || reason.isBlank() ? "标记客户端错误已处理" : reason,
                null, null,
                "errorId=" + id + (changed ? " resolved" : " already-resolved"),
                rawIp, traceId);
        return repository.findById(tenant.tenantId(), id)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("客户端错误上报不存在: " + id));
    }

    /** 进程内分钟桶：返回 true=放行，false=本分钟已超限。 */
    private boolean tryAcquire(String actorKey) {
        long minute = Instant.now().getEpochSecond() / 60;
        long[] bucket = rateBuckets.compute(actorKey, (key, prev) -> {
            if (prev == null || prev[0] != minute) {
                return new long[]{minute, 1};
            }
            prev[1] += 1;
            return prev;
        });
        return bucket[1] <= PER_USER_PER_MINUTE;
    }

    /** 用户标识脱敏：SHA-256(原始 PublicId) 取前 12 hex，前缀 u-；后台只看这个。 */
    private static String mask(PublicId actorId) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(actorId.uuid().toString().getBytes(StandardCharsets.UTF_8));
            return "u-" + HexFormat.of().formatHex(hash).substring(0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    /** 供测试/排障观察当前在桶计数（非业务 API）。 */
    List<Map.Entry<String, long[]>> debugBuckets() {
        return List.copyOf(rateBuckets.entrySet());
    }
}
