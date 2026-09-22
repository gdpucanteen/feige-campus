package com.feige.v2.platform.operation;

import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.BoardRepository;
import com.feige.v2.platform.port.OperationAuditGateway;

/**
 * 板块管理用例（契约 {@code POST /api/v2/admin/boards}）。
 *
 * <p>建板块 = 租户内唯一 {@code code}（slug）的一次写入，落一行
 * {@code operation_audit}（BOARD_CREATE）——板块是全校可见的分区结构，谁在什么时候开了哪个区
 * 必须可追溯。列表读路径走 {@code AdminReadGateway} 的 board 主体，本类不做读。
 *
 * <p>契约请求体的 {@code description} 在 board 表上没有列：非空值在这里响亮拒绝
 * （400），不是收下就丢——那会让管理员以为描述已生效。
 */
public class BoardApplicationService {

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
        if (command.description() != null && !command.description().isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "board 表没有 description 列：契约该字段当前没有落点，请先登记迁移再传");
        }
        int sortIndex = command.sortIndex() == null ? 0 : command.sortIndex();
        Board board = Board.create(PublicId.random(), tenant.tenantId(), code, command.name().trim(),
                command.requiresVerification(), sortIndex, null);
        if (!boards.insert(board)) {
            throw ErrorCode.CONFLICT.of("同校下已存在同 slug 板块: " + code);
        }
        audit(AdminAuditService.SensitiveAction.BOARD_CREATE, "board", tenant, board.id(), null,
                "name=" + board.name() + " code=" + board.code() + " sort=" + board.sortOrder(), null);
        return board;
    }

    /** 详情（冲突/幂等核对方要用）：跨租户 id 一律 404——不泄露别的学校有这个板块。 */
    public Board byId(ActiveTenant tenant, PublicId id) {
        Board board = boards.findById(id)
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
}
