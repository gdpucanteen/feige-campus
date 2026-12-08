package com.feige.v2.web.rest.admin;

import java.util.Set;
import com.feige.v2.identity.application.AdminPermissionCatalog;
import com.feige.v2.platform.operation.AdminAuditService.SensitiveAction;
import java.util.function.Supplier;
import com.feige.v2.web.config.V2ApprovalJson;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.application.ErrandAdminOrderAccess;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.AdminMfaService;
import com.feige.v2.identity.application.AdminPermissionService;
import com.feige.v2.identity.domain.HighRiskAction;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.ApprovalApplicationService;
import com.feige.v2.platform.operation.ApprovalApplicationService.ApprovalRequirement;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

/** 管理端跑腿资金处置使用同一份权限、付款事实、二次因子和审批策略。 */
@Component
public final class ErrandFundsGuard {
    private final AdminPermissionService permissions;
    private final ErrandAdminOrderAccess orders;
    private final AdminMfaService mfa;
    private final ApprovalApplicationService approvals;
    private final UnitOfWork unitOfWork;
    private final AuditTrailPort audit;
    private final TimeProvider time;
    private final ErrandFundsImpactService impacts;
    private final com.feige.v2.commerce.port.ErrandImpactReadPort facts;
    private final V2ApprovalJson json;
    private final com.feige.v2.commerce.port.ErrandActionReceiptRepository receipts;

    ErrandFundsGuard(AdminPermissionService permissions, ErrandAdminOrderAccess orders, AdminMfaService mfa,
                     ApprovalApplicationService approvals, UnitOfWork unitOfWork, AuditTrailPort audit,
                     TimeProvider time, ErrandFundsImpactService impacts,
                     com.feige.v2.commerce.port.ErrandImpactReadPort facts, V2ApprovalJson json,
                     com.feige.v2.commerce.port.ErrandActionReceiptRepository receipts) {
        this.permissions = java.util.Objects.requireNonNull(permissions);
        this.orders = java.util.Objects.requireNonNull(orders);
        this.mfa = java.util.Objects.requireNonNull(mfa);
        this.approvals = java.util.Objects.requireNonNull(approvals);
        this.unitOfWork = java.util.Objects.requireNonNull(unitOfWork);
        this.audit = java.util.Objects.requireNonNull(audit);
        this.time = java.util.Objects.requireNonNull(time);
        this.impacts = java.util.Objects.requireNonNull(impacts);
        this.facts = java.util.Objects.requireNonNull(facts);
        this.json = java.util.Objects.requireNonNull(json);
        this.receipts = java.util.Objects.requireNonNull(receipts);
    }

    void requireTradeOrders(ActiveTenant actor) {
        if (!permissions.effectivePermissions(actor).keys().contains("trade.orders")) {
            throw ErrorCode.ACCESS_DENIED.of("二手订单处置需要 trade.orders");
        }
    }

    <T> T execute(ActiveTenant actor, HttpServletRequest request, PublicId approvalId, String reason,
                  ApprovalRequirement requirement, Object intent, Class<T> receiptType, Supplier<T> action) {
        try {
            if (!actor.role().administrative()) {
                throw ErrorCode.ACCESS_DENIED.of("跑腿订单处置需要管理身份");
            }
            PublicId orderId = requirement.targetId();
            Set<String> keys = permissions.effectivePermissions(actor).keys();
            SensitiveAction operation = SensitiveAction.valueOf(requirement.action());
            String actionPermission = actionPermission(operation);
            if (operation != SensitiveAction.ORDER_FORCE_CANCEL || !keys.contains(actionPermission)) {
                authorize(keys, operation == SensitiveAction.ORDER_FORCE_CANCEL ? null : actionPermission);
            }
            ErrandOrder preview = orders.require(actor.tenantId(), orderId);
            boolean previewBound = approvalId == null
                    && (operation == SensitiveAction.ORDER_CLOSE || operation == SensitiveAction.ORDER_FORCE_CANCEL)
                    && intent instanceof AdminOrderActions.OrderActionRequest body
                    && body.expectedVersion() != null && body.impactRevision() != null;
            // 原免审批预览由订单锁内复核；初始读已发生付款也不能提前变成另一种执行。
            String permission = previewBound ? null : permissionFor(operation, preview);
            authorize(keys, permission);
            boolean gated = permission != null || approvalId != null;
            var key = V2Requests.idempotencyKey(request);
            if (key == null) throw ErrorCode.VALIDATION_FAILED.of("资金处置必须提供 Idempotency-Key");
            var identity = new ApprovalApplicationService.ExecutionIdentity(fingerprint(key.value()),
                    fingerprint(json.write(new ExecutionIntent(request.getMethod(),request.getRequestURI(),key.value(),intent))));
            if(gated && approvalId!=null) {
                var recovered=approvals.recoverBoundReceipt(actor,approvalId,requirement,identity,
                        raw -> json.read(raw,receiptType));
                if(recovered.isPresent()) return recovered.get();
            }
            if (gated) {
                // 只有新执行消耗 MFA；失败计数在资金事务外持久化。
                mfa.requireSecondFactor(actor, V2Requests.context(request), HighRiskAction.ORDER_FUNDS_ACTION,
                        request.getHeader("X-MFA-Code"));
                if (approvalId == null) {
                    throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of("资金处置需要已复核的审批单");
                }
            }
            return unitOfWork.inTransaction(() -> {
                if(operation == SensitiveAction.ORDER_FORCE_COMPLETE || operation == SensitiveAction.ESCROW_RELEASE) {
                    facts.lockRider(actor.tenantId(),preview.riderId());
                }
                facts.lockSource(actor.tenantId(), preview.source() == null ? null : preview.source().sourceOrderId());
                ErrandOrder current = orders.requireForUpdate(actor.tenantId(), orderId);
                // 等待源单/订单锁期间可能已经撤权；读原回执也必须重查当前权限。
                authorize(permissions.effectivePermissions(actor).keys(), permission);
                var original = receipts.find(actor.tenantId(), actor.actorId(), identity.keyHash());
                if (original.isPresent()) {
                    var receipt = original.get();
                    if (!receipt.orderId().equals(orderId) || !receipt.fingerprint().equals(identity.fingerprint())) {
                        throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("原请求键的订单或处置内容不一致");
                    }
                    return json.read(receipt.json(), receiptType);
                }
                if (!gated) {
                    if (!(intent instanceof AdminOrderActions.OrderActionRequest body)
                            || body.expectedVersion() == null || body.impactRevision() == null) {
                        throw ErrorCode.VALIDATION_FAILED.of("免审批跑腿处置必须携带预览版本和影响摘要");
                    }
                    // 在资金分级前识别过期预览，包含 CLOSE 等待行锁时发生付款的情况。
                    if (body.expectedVersion() != current.version() || current.paymentState().fundsArrived()
                            || current.compensatesRiderOnCancel()) {
                        throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("订单版本已变化，请重新预览");
                    }
                }
                if(!java.util.Objects.equals(preview.riderId(),current.riderId())
                        || !java.util.Objects.equals(preview.source(),current.source())) {
                    throw (gated ? ErrorCode.CONFLICT : ErrorCode.OPTIMISTIC_LOCK_CONFLICT)
                            .of("订单履约归属已变化，请重新预览");
                }
                String currentPermission = permissionFor(operation, current);
                if (!java.util.Objects.equals(permission, currentPermission)) {
                    throw (gated ? ErrorCode.CONFLICT : ErrorCode.OPTIMISTIC_LOCK_CONFLICT)
                            .of("订单资金状态已变化，请重新核对处置影响");
                }
                authorize(permissions.effectivePermissions(actor).keys(), currentPermission);
                if (gated) {
                    T result = approvals.executeBound(actor, approvalId, requirement, identity, () -> {
                        var commitment = approvals.errandCommitment(actor, approvalId)
                                .orElseThrow(() -> ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of("审批缺少冻结决定"));
                        var frozen = json.read(commitment.decisionJson(), V2AdminErrandPreviewController.Preview.class);
                        if (!frozen.action().equals(requirement.action()) || !frozen.orderId().equals(orderId.value())
                                || commitment.orderVersion() != current.version()) {
                            throw ErrorCode.CONFLICT.of("审批的订单版本或具体处置决定已变化");
                        }
                        var decision = com.feige.v2.commerce.application.ErrandFundsPreview.Action.valueOf(requirement.action());
                        var amount = requirement.amountMinor() == null ? null :
                                com.feige.v2.kernel.money.Money.ofMinor(requirement.amountMinor(), requirement.currency());
                        var actual = impacts.readForExecution(actor, current, decision, amount, facts.forExecution());
                        if (!actual.feasible() || !commitment.matches(actual.orderVersion(), actual.impactRevision())) {
                            throw ErrorCode.CONFLICT.of("审批的资金影响已变化，请重新预览和申请");
                        }
                    }, action, json::write, raw -> json.read(raw, receiptType));
                    return saveReceipt(actor, identity, orderId, result);
                }
                var body = (AdminOrderActions.OrderActionRequest) intent;
                var decision = com.feige.v2.commerce.application.ErrandFundsPreview.Action.valueOf(requirement.action());
                var actual = impacts.readForExecution(actor, current, decision, null, facts.forExecution());
                if (!actual.feasible() || actual.approvalRequired() || actual.mfaRequired()
                        || !body.impactRevision().equals(actual.impactRevision())) {
                    throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("处置影响已变化，请重新预览");
                }
                T result = action.get();
                return saveReceipt(actor, identity, orderId, result);
            });
        } catch (V2Exception rejected) {
            try {
                audit.deny(actor, requirement.action(), requirement.targetType(), requirement.targetId().value(),
                        reason, time.now(), TraceIdFilter.of(request));
            } catch (RuntimeException auditFailure) {
                rejected.addSuppressed(auditFailure);
            }
            throw rejected;
        }
    }

    private <T> T saveReceipt(ActiveTenant actor, ApprovalApplicationService.ExecutionIdentity identity,
                              PublicId orderId, T result) {
        receipts.insert(new com.feige.v2.commerce.port.ErrandActionReceiptRepository.Receipt(
                actor.tenantId(), actor.actorId(), identity.keyHash(), orderId,
                identity.fingerprint(), json.write(result), time.now()));
        return result;
    }

    private record ExecutionIntent(String method,String path,String key,Object body) {}

    private static String fingerprint(String intent) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(intent.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    /** 预览和持锁执行按同一订单事实判断：即使本单不退款，来源订单仍可能产生骑手补偿。 */
    static String permissionFor(SensitiveAction operation, ErrandOrder order) {
        if (operation == SensitiveAction.ORDER_CLOSE || operation == SensitiveAction.ORDER_FORCE_CANCEL) {
            if (!order.paymentState().fundsArrived() && !order.compensatesRiderOnCancel()) {
                return null;
            }
            if (operation == SensitiveAction.ORDER_CLOSE) {
                throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("已有付款或骑手补偿，不能关闭跑腿订单");
            }
        }
        return actionPermission(operation);
    }

    ErrandOrder previewOrder(ActiveTenant actor, PublicId id, SensitiveAction operation,
                             com.feige.v2.commerce.port.ErrandImpactReadPort facts) {
        if (!actor.role().administrative()) throw ErrorCode.ACCESS_DENIED.of("跑腿处置需要管理身份");
        Set<String> keys = permissions.effectivePermissions(actor).keys();
        String candidate = actionPermission(operation);
        if (operation == SensitiveAction.ORDER_FORCE_CANCEL && !keys.contains(candidate)) {
            authorize(keys, null);
        } else {
            authorize(keys, candidate);
        }
        var root = facts.accessRoot(actor.tenantId(), id);
        if (root == null) throw ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在");
        if (operation == SensitiveAction.ORDER_FORCE_CANCEL) {
            authorize(keys, root.fundsArrived() || root.riderCompensation() ? candidate : null);
        }
        ErrandOrder order = orders.require(actor.tenantId(), id);
        if (operation != SensitiveAction.ORDER_CLOSE) authorize(keys, permissionFor(operation, order));
        return order;
    }

    private static String actionPermission(SensitiveAction operation) {
        return switch (operation) {
            case FORCE_REFUND -> AdminPermissionCatalog.ERRAND_REFUND;
            case ORDER_FORCE_COMPLETE -> AdminPermissionCatalog.ERRAND_COMPLETE;
            case ESCROW_RELEASE -> AdminPermissionCatalog.ERRAND_RETRY_EARNINGS;
            case ORDER_FORCE_CANCEL -> AdminPermissionCatalog.ERRAND_CANCEL;
            case ORDER_CLOSE -> null;
            case ERRAND_DISPUTE_RESOLVE, ERRAND_CONFIRM_DISPUTE_UPHOLD, ERRAND_CONFIRM_DISPUTE_REJECT,
                    ERRAND_POSTSALE_DISPUTE_UPHOLD, ERRAND_POSTSALE_DISPUTE_REJECT -> AdminPermissionCatalog.ERRAND_RESOLVE_DISPUTE;
            case ERRAND_RIDER_DEFAULT -> AdminPermissionCatalog.ERRAND_RIDER_DEFAULT;
            default -> throw ErrorCode.VALIDATION_FAILED.of("该动作不适用于跑腿订单");
        };
    }

    private static void authorize(Set<String> keys, String permission) {
        if (permission == null) {
            if (!keys.contains("errand.orders") && !keys.contains("trade.orders")) {
                throw ErrorCode.ACCESS_DENIED.of("未付款跑腿处置需要订单管理权限");
            }
        } else if (!keys.contains(permission)) {
            throw ErrorCode.ACCESS_DENIED.of("缺少跑腿资金动作权限 " + permission);
        }
    }
}
