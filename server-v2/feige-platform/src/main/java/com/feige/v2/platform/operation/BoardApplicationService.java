package com.feige.v2.platform.operation;

import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.BoardRepository;
import com.feige.v2.platform.port.OperationAuditGateway;

/**
 * 板块管理用例（契约 {@code POST /api/v2/admin/boards}）。
 *
 * <p>建板块 = 租户内唯一 {@code code}（slug）的一次写入，落一行
 * {@code operation_audit}（BOARD_CREATE）——板块是全校可见的分区结构，谁在什么时候开了哪个区
 * 必须可追溯。管理端列表读路径走 {@code AdminReadGateway} 的 board 主体；用户侧只读列表
 * （契约 {@code GET /api/v2/boards}）由 {@link #activeBoards} 提供，只出 active 板块。
 *
 * <p>契约请求体的 {@code description} 自 V156 起是 board 表的真实列（可空、≤200 字）：
 * 超长在这里响亮拒绝（400），不是等到 INSERT 才 500；空白归一为未填。
 */
public class BoardApplicationService {

    private static final int MAX_PAGE_SIZE = 100;

    private final BoardRepository boards;
    private final OperationAuditGateway audit;
    private final TimeProvider time;

    public BoardApplicationService(BoardRepository boards, OperationAuditGateway audit, TimeProvider time) {
        this.boards = Objects.requireNonNull(boards, "boards");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 建单命令：字段与契约 {@code BoardCreateRequest} 一一对应。 */
    public record CreateBoard(String name, String slug, String description, boolean requiresVerification,
                              Integer sortIndex) {
    }

    /** 编辑命令：slug/code 是板块身份，建后不可改；其余五格（名称/描述/认证/排序/上下线）全量覆盖。 */
    public record UpdateBoard(String name, String description, boolean requiresVerification,
                              Integer sortIndex, String state) {
    }

    /** 用户侧板块列表：schoolId 取服务端签发的租户，请求参数里没有它的位置。 */
    public CursorPage<Board> activeBoards(long tenantId, PublicId cursor, int limit) {
        require(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "租户缺失");
        requirePaging(limit);
        return boards.listActive(tenantId, cursor, limit);
    }

    public Board create(ActiveTenant tenant, CreateBoard command) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(command, "command");
        requireAdmin(tenant, "创建板块");
        require(command.name() != null && !command.name().isBlank(), ErrorCode.VALIDATION_FAILED, "板块名称缺失");
        require(command.slug() != null && !command.slug().isBlank(), ErrorCode.VALIDATION_FAILED,
                "板块 slug 缺失（唯一键 code 的来源）");
        String code = command.slug().trim();
        require(code.matches("[a-z0-9-]{1,32}"), ErrorCode.VALIDATION_FAILED,
                "slug 只允许小写字母/数字/连字符，长度 1~32: " + code);
        require(command.name().trim().length() <= 32, ErrorCode.VALIDATION_FAILED, "板块名称超长（契约上限 32）");
        if (command.description() != null && command.description().length() > Board.MAX_DESCRIPTION_CHARS) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "板块描述超长（契约上限 " + Board.MAX_DESCRIPTION_CHARS + "）");
        }
        int sortIndex = command.sortIndex() == null ? 0 : command.sortIndex();
        Board board = Board.create(PublicId.random(), tenant.tenantId(), code, command.name().trim(),
                command.requiresVerification(), sortIndex, command.description());
        if (!boards.insert(board)) {
            throw ErrorCode.CONFLICT.of("同校下已存在同 slug 板块: " + code);
        }
        audit(AdminAuditService.SensitiveAction.BOARD_CREATE, "board", tenant, board.id(), null,
                "name=" + board.name() + " code=" + board.code() + " sort=" + board.sortOrder(), null);
        return board;
    }

    /**
     * 编辑板块（契约 {@code PUT /api/v2/admin/boards/{boardId}}，V157）。
     *
     * <p>建板块只是起点：勾错"仅认证学生可发帖"、排序想调、板块想下线，都必须能改。这里
     * 全量覆盖五个可编辑面，slug/code 与 kind 不动（它们是板块身份）；{@code version} 做乐观锁，
     * 并发修改返回 409 而不是最后写入者静默覆盖。改动落 {@code operation_audit}（BOARD_UPDATE）。
     */
    public Board update(ActiveTenant tenant, PublicId id, UpdateBoard command) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(command, "command");
        requireAdmin(tenant, "编辑板块");
        Board current = byId(tenant, id);
        require(command.name() != null && !command.name().isBlank(), ErrorCode.VALIDATION_FAILED, "板块名称缺失");
        require(command.name().trim().length() <= 32, ErrorCode.VALIDATION_FAILED, "板块名称超长（契约上限 32）");
        if (command.description() != null && command.description().length() > Board.MAX_DESCRIPTION_CHARS) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "板块描述超长（契约上限 " + Board.MAX_DESCRIPTION_CHARS + "）");
        }
        int sortIndex = command.sortIndex() == null ? current.sortOrder() : command.sortIndex();
        boolean active = switch (command.state() == null ? current.state() : command.state().trim()) {
            case "ACTIVE" -> true;
            case "INACTIVE" -> false;
            default -> throw ErrorCode.VALIDATION_FAILED.of("板块状态只允许 ACTIVE / INACTIVE");
        };
        Board next = current.withEdits(command.name().trim(), command.description(),
                command.requiresVerification(), sortIndex, active);
        if (!boards.update(next, current.version())) {
            throw ErrorCode.CONFLICT.of("板块已被他人修改，请刷新后重试");
        }
        audit(AdminAuditService.SensitiveAction.BOARD_UPDATE, "board", tenant, next.id(),
                "name=" + current.name() + " desc=" + current.description() + " verifiedOnly="
                        + current.verifiedOnly() + " sort=" + current.sortOrder() + " state=" + current.state(),
                "name=" + next.name() + " desc=" + next.description() + " verifiedOnly="
                        + next.verifiedOnly() + " sort=" + next.sortOrder() + " state=" + next.state(), null);
        return next.withVersion(current.version() + 1);
    }

    /** 详情（冲突/幂等核对方要用）：跨租户 id 一律 404——不泄露别的学校有这个板块。 */
    public Board byId(ActiveTenant tenant, PublicId id) {        Board board = boards.findById(id)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("板块不存在: " + id));
        tenant.requireSameTenant(board.tenantId());
        return board;
    }

    private static void requireAdmin(ActiveTenant tenant, String action) {
        Objects.requireNonNull(tenant, "tenant");
        if (!tenant.isAdmin()) {
            throw ErrorCode.ACCESS_DENIED.of("执行 " + action + " 需要管理员角色");
        }
    }

    /** 与 {@link OperationApplicationService} 同一条留痕口径：动作码来自目录，targetType 用真实表名。 */
    private void audit(AdminAuditService.SensitiveAction action, String targetType, ActiveTenant tenant,
                       PublicId targetId, String before, String after, String reason) {
        audit.append(new OperationAuditGateway.OperationAuditEntry(PublicId.random(), tenant.tenantId(),
                tenant.actorId(), tenant.role(), action.actionCode(), targetType, targetId, before, after, reason,
                null, null, null, time.now(), OperationAuditGateway.Outcome.ALLOWED));
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }

    private static void requirePaging(int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~" + MAX_PAGE_SIZE);
        }
    }
}
