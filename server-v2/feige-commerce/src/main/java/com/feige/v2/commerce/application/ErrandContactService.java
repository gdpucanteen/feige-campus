package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.ContactDirectoryPort;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 真实手机号展示窗口服务（E01）。
 *
 * <p>口径：履约中（接单→送达）订单参与方互相可见真实号码；完成后按订单快照分钟数继续展示；
 * 窗口关闭后普通响应只给脱敏号，管理员走专用敏感端点（capability+原因+审计在交付层强制）。
 * 号码来源 {@code account.phone_ciphertext}（ContactDirectoryPort）；解密结果不落日志、
 * 不进错误信息、不进通知参数。跑腿不提供站内 IM——本服务是唯一的联系方式出口。
 */
public class ErrandContactService {

    private final ErrandOrderRepository orders;
    private final ContactDirectoryPort directory;
    private final TimeProvider time;

    public ErrandContactService(ErrandOrderRepository orders, ContactDirectoryPort directory, TimeProvider time) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.time = Objects.requireNonNull(time, "time");
    }

    /**
     * @param phone      真实号码或服务端脱敏号
     * @param masked     true=脱敏（窗口已关闭）；false=真实号码（窗口内）
     * @param hidden     true=不可见（非参与方/未绑定/窗口关闭且无脱敏）
     * @param visibleUntil 展示截止（服务端时间，用户端倒计时依据）；null=履约中
     */
    public record ContactView(String phone, boolean masked, boolean hidden, Instant visibleUntil,
                              boolean hasPhone) {
    }

    /**
     * 订单参与方的联系方式查看。viewer 必须是发布者或骑手（管理员走 adminContactView）。
     */
    public ContactView participantContact(long tenantId, PublicId orderId, PublicId targetAccountId,
                                          ActiveTenant viewer) {
        ErrandOrder order = orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在: " + orderId));
        boolean participant = order.publisherId().equals(viewer.actorId())
                || (order.riderId() != null && order.riderId().equals(viewer.actorId()));
        Invariant.check(participant, ErrorCode.ACCESS_DENIED, "只有订单参与方可以查看联系方式");
        return contactFor(order, targetAccountId);
    }

    /**
     * 管理员敏感查看（窗口关闭后的唯一合法入口）；capability/原因/审计由交付层强制。
     *
     * <p>与参与方视图的关键差别（P1-14）：管理员查看<b>不受展示窗口约束</b>——契约把它声明为
     * "窗口关闭后的唯一入口"，故这里直取真实号码；只在该方手机号事实缺失时才如实返回
     * {@code hidden=true}（不得伪装成"成功的脱敏视图"，否则调用方无法区分"事实缺失"与"窗口已过"）。
     *
     * <p>同时按契约把 {@code targetAccountId} 收窄为该订单的发布者或骑手（契约：userId"须为该订单
     * 发布者或骑手"）：号码出口只对订单参与方有意义，收窄后即便入参是库里其他账号也取不到号码——
     * 否则本端点会变成"按账号枚举全租户真实号码"的入口（方向从 fail-closed 翻成泄漏）。
     */
    public ContactView adminContactView(long tenantId, PublicId orderId, PublicId targetAccountId,
                                        ActiveTenant admin) {
        Invariant.check(admin.isAdmin(), ErrorCode.ACCESS_DENIED, "只有管理员可以敏感查看联系方式");
        return authorizedContact(tenantId, orderId, targetAccountId, admin, true);
    }

    /** 管理端细粒度授权后的读取。沿用参与方归属校验与管理端审计窗口例外。 */
    public ContactView authorizedContact(long tenantId, PublicId orderId, PublicId targetAccountId, ActiveTenant admin,
                                         boolean builtInRole) {
        admin.requireSameTenant(tenantId);
        var parties = orders.contactParties(tenantId, orderId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在: " + orderId));
        boolean party = parties.publisher().equals(targetAccountId) || targetAccountId.equals(parties.rider());
        Invariant.check(party, ErrorCode.VALIDATION_FAILED,
                "查看目标不是该订单的参与方（userId 须为发布者或骑手）");
        boolean outsideWindowAllowed = builtInRole && switch (admin.role()) {
            case SCHOOL_ADMIN, PLATFORM_ADMIN -> true;
            default -> false;
        };
        boolean open = parties.state().accepted() && (parties.completedAt() == null
                || time.now().isBefore(parties.completedAt().plusSeconds(parties.visibleMinutes() * 60L)));
        if (!outsideWindowAllowed && !open) {
            return new ContactView(null, false, true, null, false);
        }
        return realPhoneFor(tenantId, targetAccountId);
    }

    /**
     * 用户档案投影（E09）的联系方式半区：只有脱敏号与绑定事实。
     * 真实号码不经此路径——档案投影不需要它，少一条出口就少一处泄漏面。
     */
    public ProfileContact profileContact(long tenantId, PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        boolean bound = directory.hasPhone(tenantId, accountId);
        return new ProfileContact(bound ? directory.maskedPhone(tenantId, accountId).orElse(null) : null, bound);
    }

    /** 档案联系方式投影：{@code phoneBound=true} 且 {@code maskedPhone=null} 表示绑定过但脱敏不可用。 */
    public record ProfileContact(String maskedPhone, boolean phoneBound) {
    }

    private ContactView contactFor(ErrandOrder order, PublicId targetAccountId) {
        Instant now = time.now();
        boolean inWindow = windowOpen(order, now);
        if (inWindow) {
            Optional<String> real = directory.realPhone(order.tenantId(), targetAccountId);
            if (real.isPresent()) {
                return new ContactView(real.get(), false, false, windowUntil(order), true);
            }
            return new ContactView(null, false, true, windowUntil(order), false);
        }
        Optional<String> masked = directory.maskedPhone(order.tenantId(), targetAccountId);
        return masked.map(s -> new ContactView(s, true, false, null, true))
                .orElseGet(() -> new ContactView(null, true, true, null, false));
    }

    /**
     * 管理员敏感查看专用：直取真实号码、**不判展示窗口**。号码事实缺失时如实返回
     * {@code hidden=true, phone=null}。{@code visibleUntil} 恒为 null——管理员不受窗口约束，
     * 且管理端回执（{@code AdminErrandContactView}）本就不携带该字段。
     */
    private ContactView realPhoneFor(long tenantId, PublicId targetAccountId) {
        return directory.realPhone(tenantId, targetAccountId)
                .map(phone -> new ContactView(phone, false, false, null, true))
                .orElseGet(() -> new ContactView(null, false, true, null, false));
    }

    /** 窗口判定：履约中（接单后未完成）恒开；完成后按快照分钟数从完成时刻起算。 */
    private boolean windowOpen(ErrandOrder order, Instant now) {
        if (!order.orderState().accepted()) {
            return false;
        }
        if (order.completedAt() == null) {
            return true;
        }
        Instant until = windowUntil(order);
        return until != null && now.isBefore(until);
    }

    private Instant windowUntil(ErrandOrder order) {
        if (order.completedAt() == null) {
            return null;
        }
        return order.completedAt().plusSeconds(order.policy().phoneVisibleMinutes() * 60L);
    }
}
