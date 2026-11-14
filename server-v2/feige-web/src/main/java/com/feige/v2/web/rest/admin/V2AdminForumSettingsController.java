package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.ForumSettingsService;
import com.feige.v2.platform.port.OperationAuditGateway;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 论坛设置中心（论坛执行计划 B5）：注册表全部运行键的管理端读写 + 变更历史。
 *
 * <p>保存走乐观锁（expectedVersion）+ 变更理由必填；每次保存**另写一行 append-only 审计**
 * （{@code FORUM_SETTINGS_UPDATE}），before/after 只带本批改动的那几个键。
 *
 * <p>为什么行内 version/reason 不算变更记录（W2-T-P1-001）：那是同一行的四个覆盖列，
 * 改第二次就把第一次的理由和旧值一起抹掉——"谁在什么时候把提现总开关从开改成关、后来又改回来"
 * 这类问题在库里查不到答案。审计表是 append-only 的，历史才是真的历史。
 *
 * <p>生效语义：各域装配层是 Supplier（每次请求读 ForumSettingsService 当前缓存），
 * 保存后下一请求即热生效，不需要重启；"调键只影响之后创建/送审的单据"这类时点语义
 * 写在对应注册表条目里。
 *
 * <p>2026-11-07 修复：overrides 原本声明 {@code Map<String, ? extends Number>}，
 * 表态档位两键（reaction.publicKinds / reaction.primaryKind）是字符串，经这条写入口
 * 永远进不来——注册表声明了、client 接口也下发了、但管理员改不动。改为 Object 后由
 * 注册表逐键做类型与值域校验（整数键也接受纯数字字符串，非数字一律 400）。
 *
 * <p>2026-11-10（W3-F-P1-001）：{@code forum_setting} 是 GLOBAL 单行（V52 建表无 tenant_id），
 * 写入权只属平台管理员（{@code AdminPermissionCatalog} 已把 {@code forum.settings} 从校级排除集里拿掉），
 * 契约 {@code x-roles} 同步收窄为 PLATFORM_ADMIN。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminForumSettingsController {

    /** 变更历史的行数上限（与审计查询同源）。 */
    private static final int HISTORY_MAX_LIMIT = 200;

    private final ForumSettingsService settings;
    private final AdminAuditService adminAudit;

    public V2AdminForumSettingsController(ForumSettingsService settings, AdminAuditService adminAudit) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
    }

    @GetMapping("/forum/settings")
    public ForumSettingsView get(HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        var resolved = settings.current();
        return new ForumSettingsView(resolved.values(), resolved.version(), null, null,
                Instant.now());
    }

    @PutMapping("/forum/settings")
    public ForumSettingsView update(@RequestBody @Valid ForumSettingsUpdateRequest body,
                                    HttpServletRequest request) {
        var admin = V2AdminRequests.administrator(request);
        // before 必须来自同一次 CAS（applyChange 的返回），不能先 current() 再 update()：
        // current() 带 60s 缓存，另一个人在这 60s 内改过的值会变成审计里的假 before。
        ForumSettingsService.Change change = settings.applyChange(new java.util.HashMap<>(body.overrides()),
                body.expectedVersion(), body.reason(), admin.actorId().value());
        Map<String, Object> after = change.after();

        Set<String> changed = new java.util.TreeSet<>(body.overrides().keySet());
        adminAudit.record(admin, AdminAuditService.SensitiveAction.FORUM_SETTINGS_UPDATE,
                TARGET_TYPE, null, body.reason(), null,
                summary(change.before(), changed), summary(after, changed) + ";version=" + change.version(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));

        return new ForumSettingsView(after, change.version(), body.reason(), admin.actorId().value(),
                Instant.now());
    }

    /**
     * 变更历史（append-only 审计行的只读投影）。
     *
     * <p>权限：走 {@code forum.settings}（只有平台管理员持有）。历史里必然包含**其他管理员**的行，
     * 这是本端点存在的意义——按操作者收窄的话，"这行被谁改过"就永远只看得到自己。
     */
    @GetMapping("/forum/settings/history")
    public ForumSettingChangeList history(@RequestParam(required = false) String cursor,
                                          @RequestParam(defaultValue = "20") int limit,
                                          HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        int effectiveLimit = Math.min(Math.max(limit, 1), HISTORY_MAX_LIMIT);
        CursorPage<OperationAuditGateway.OperationAuditEntry> page = adminAudit.listGlobalChanges(
                AdminAuditService.SensitiveAction.FORUM_SETTINGS_UPDATE, TARGET_TYPE,
                parseCursor(cursor), effectiveLimit);
        List<ForumSettingChange> items = new ArrayList<>(page.items().size());
        for (OperationAuditGateway.OperationAuditEntry entry : page.items()) {
            items.add(new ForumSettingChange(entry.id().value(), entry.actorId().value(),
                    AdminStateVocabulary.emitOrOmit("AdminForumSettingChange.actorRole",
                            entry.actorRole() == null ? null : entry.actorRole().name()),
                    entry.reason(), entry.beforeSummary(), entry.afterSummary(), entry.occurredAt()));
        }
        return new ForumSettingChangeList(items, page.nextCursor(), page.hasMore());
    }

    private static final String TARGET_TYPE = "forum_setting";

    /** {@code key=value;key=value}：审计摘要列按"人能读的一段话"存，不塞 JSON（加密列里再套结构只是多一次转义）。 */
    private static String summary(Map<String, Object> values, Set<String> keys) {
        StringBuilder text = new StringBuilder();
        for (String key : keys) {
            if (text.length() > 0) {
                text.append(';');
            }
            text.append(key).append('=').append(values == null ? null : values.get(key));
        }
        return text.toString();
    }

    private static PublicId parseCursor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return PublicId.parse(raw);
        } catch (IllegalArgumentException malformed) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("游标必须是合法的资源 ID");
        }
    }

    /** 契约 {@code AdminForumSettings}（values 键集 = 注册表；值经注册表归一为 Object，运行时仍是 Integer 实例，JSON 线格式不变）。 */
    public record ForumSettingsView(Map<String, Object> values, long version, String reason,
                                    String updatedBy, Instant updatedAt) {
    }

    /** 契约 {@code AdminForumSettingsUpdateRequest}（值是 Object：整数键走 Number/数字串，档位键走字符串）。 */
    public record ForumSettingsUpdateRequest(@NotNull Long expectedVersion,
                                             @NotBlank @jakarta.validation.constraints.Size(min = 2, max = 200)
                                             String reason,
                                             @NotNull Map<String, Object> overrides) {
    }

    /** 契约 {@code AdminForumSettingChange}：一行 = 一次保存，before/after 是本批改动键的 "key=value" 串。 */
    public record ForumSettingChange(String id, String actorId, String actorRole, String reason,
                                     String before, String after, Instant occurredAt) {
    }

    /** 契约 {@code AdminForumSettingChangeList}。 */
    public record ForumSettingChangeList(List<ForumSettingChange> items, String nextCursor, boolean hasMore) {
    }
}
