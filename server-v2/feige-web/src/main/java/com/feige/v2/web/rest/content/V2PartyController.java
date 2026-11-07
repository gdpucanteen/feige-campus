package com.feige.v2.web.rest.content;

import java.util.Objects;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.content.application.CommandContext;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentPartyState;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 组局报名的交付面（契约 {@code partyJoin} / {@code partyQuit}，组局 v1 2026-10-14）。
 *
 * <p>本类只做三件事：取服务端签发的租户与身份快照、把路径 ID 绑成领域标识、把组局态翻成回执。
 * 谁能报名（先能读）、作者不可报名自己的局、截止/满员/重复报名的幂等裁决全部留在
 * {@link ContentApplicationService} 与 {@code PartyRepository}——交付层复制任何一条判定，
    * 都会出现"报名按钮放行了、计数却拒绝"的第二套真相。
 *
 * <p><b>幂等</b>：报名/退出天然幂等（成员行唯一键 + 条件 UPDATE），但仍要求
 * {@code Idempotency-Key} 头——与内容域全部写操作同一口径，弱网重试不会产生第二行事实。
 * 响应是动作后的完整回执（当前有效报名数），客户端无需再拉一次详情。
 */
@RestController
@RequestMapping("/api/v2/contents")
public class V2PartyController {

    private final ContentApplicationService contents;
    private final StudentVerificationApplicationService profiles;

    public V2PartyController(ContentApplicationService contents,
                             StudentVerificationApplicationService profiles) {
        this.contents = Objects.requireNonNull(contents, "contents");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
    }

    /** 报名（契约 {@code POST /api/v2/contents/{id}/party/join}）：满员/已关闭 409、截止/非组局 400、报名自己的局 403。 */
    @PostMapping("/{id}/party/join")
    public PartyActionReceipt join(@PathVariable String id, HttpServletRequest request) {
        return receiptOf(contents.joinParty(commandContext(request), requireId(id)));
    }

    /** 退出报名（契约 {@code POST /api/v2/contents/{id}/party/quit}）：从未报名 400，重复退出幂等。 */
    @PostMapping("/{id}/party/quit")
    public PartyActionReceipt quit(@PathVariable String id, HttpServletRequest request) {
        return receiptOf(contents.quitParty(commandContext(request), requireId(id)));
    }

    /** 关闭报名（契约 {@code POST /api/v2/contents/{id}/party/close}，P0-4/8）：仅组织者；幂等空操作。 */
    @PostMapping("/{id}/party/close")
    public PartyActionReceipt close(@PathVariable String id, HttpServletRequest request) {
        return receiptOf(contents.closeParty(commandContext(request), requireId(id)));
    }

    /** 报名名册（契约 {@code GET /api/v2/contents/{id}/party/members}，P0-8）：仅组织者与同校管理员。 */
    @GetMapping("/{id}/party/members")
    public PartyMembersView members(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        com.feige.v2.kernel.id.PublicId contentId = requireId(id);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        CommandContext ctx = new CommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(),
                V2Requests.idempotencyKey(request), com.feige.v2.web.error.TraceIdFilter.of(request));
        return new PartyMembersView(contents.partyMembers(ctx, contentId).stream()
                .map(member -> new MemberView(member.accountId(), member.joinedAt()))
                .toList());
    }

    /** 契约 {@code PartyActionReceipt}：动作后的当前有效报名数。 */
    public record PartyActionReceipt(int signedUpCount) {
    }

    /** 契约 {@code PartyMembersView}：名册（按加入时间升序）。 */
    public record PartyMembersView(java.util.List<MemberView> items) {
    }

    /** 契约 {@code PartyMember}。 */
    public record MemberView(String accountId, java.time.Instant joinedAt) {
    }

    private static PartyActionReceipt receiptOf(ContentPartyState state) {
        return new PartyActionReceipt(state.signedUpCount());
    }

    /**
     * 写命令上下文：与 {@link V2ContentController} 同一构造口径——认证状态与认证学校取身份上下文的
     * 服务端快照（不读请求体），幂等键取 {@code Idempotency-Key} 头（缺失直接 400）。
     */
    private CommandContext commandContext(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("组局写操作必须携带 Idempotency-Key 头");
        }
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new CommandContext(actor, snapshot.status(), snapshot.verificationSchoolId(), key,
                TraceIdFilter.of(request));
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
