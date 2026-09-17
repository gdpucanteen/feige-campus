package com.feige.service.domain.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.user.entity.Vip;
import com.feige.service.domain.payment.service.PayConfigService;
import com.feige.service.domain.payment.service.PayRecordService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.user.mapper.VipMapper;
import com.feige.service.domain.user.service.VipService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 会员服务实现
 * 修复 Sec-C4: activateVip 现在需要验证支付订单
 *
 * SVC-015修复: VIP 并发重复激活 — 使用 CAS insertIfNoActiveVip 原子插入
 * SVC-038修复: VIP 价格从 PayConfig 表读取，不再硬编码
 * SVC-039修复: 超额支付退款差额 — 金额不匹配时退款多付部分
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VipServiceImpl extends ServiceImpl<VipMapper, Vip> implements VipService {

    private final PayRecordService payRecordService;
    private final PayConfigService payConfigService;
    private final PaymentService paymentService;

    @Override
    public Vip getMyVip(String userId) {
        Vip vip = getOne(new LambdaQueryWrapper<Vip>()
                .eq(Vip::getUserId, userId)
                .orderByDesc(Vip::getCreateTime)
                .last("LIMIT 1"), false);

        // BUG-P2-47修复: getMyVip() 仅查询，不执行写操作
        // 过期状态更新由 expireVipIfNeeded() 方法处理，由定时任务调用
        // 查询时仅标记返回对象的 state，不写 DB
        if (vip != null && vip.getState() != null && vip.getState() == 1 && vip.getExpireTime() != null
                && vip.getExpireTime().isBefore(LocalDateTime.now())) {
            vip.setState(2); // 已过期（仅修改返回对象，不写 DB）
        }
        return vip;
    }

    /**
     * BUG-P2-47修复: VIP 过期状态更新 — 由定时任务调用，避免读方法包含写副作用
     * 使用 CAS 原子更新状态，防止并发覆盖
     */
    @Override
    public void expireVipIfNeeded(String userId) {
        Vip vip = getOne(new LambdaQueryWrapper<Vip>()
                .eq(Vip::getUserId, userId)
                .eq(Vip::getState, 1)
                .orderByDesc(Vip::getCreateTime)
                .last("LIMIT 1"), false);

        if (vip != null && vip.getExpireTime() != null
                && vip.getExpireTime().isBefore(LocalDateTime.now())) {
            update(new LambdaUpdateWrapper<Vip>()
                    .eq(Vip::getId, vip.getId())
                    .eq(Vip::getState, 1)
                    .set(Vip::getState, 2)
                    .set(Vip::getUpdateTime, LocalDateTime.now()));
            log.info("VIP过期状态更新: userId={}, vipId={}", userId, vip.getId());
        }
    }

    /**
     * BUG-2修复: 全量过期扫描 — 将所有已到期但仍为 state=1 的 VIP 记录 CAS 置 2。
     * 供定时任务兜底调用（expireVipIfNeeded 只处理单用户），
     * CAS 条件 (state=1 AND expireTime < now) 保证幂等且并发安全。
     *
     * @return 过期状态被更新的记录数
     */
    @Override
    public int expireAllExpiredVips() {
        return baseMapper.update(null, new LambdaUpdateWrapper<Vip>()
                .eq(Vip::getState, 1)
                .isNotNull(Vip::getExpireTime)
                .lt(Vip::getExpireTime, LocalDateTime.now())
                .set(Vip::getState, 2)
                .set(Vip::getUpdateTime, LocalDateTime.now()));
    }

    @Override
    public boolean isVip(String userId) {
        Vip vip = getMyVip(userId);
        return vip != null && vip.getState() != null && vip.getState() == 1;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Vip activateVip(String userId, int vipType, String orderNum) {
        if (vipType < 1 || vipType > 3) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "无效的会员类型");
        }

        // 修复 Sec-C4: 必须提供支付订单号
        if (!StringUtils.hasText(orderNum)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "缺少支付订单号，无法激活会员");
        }

        // 验证支付记录是否存在且已支付
        PayRecord payRecord = payRecordService.getByOrderNum(orderNum, userId);
        if (payRecord == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "支付订单不存在");
        }
        if (payRecord.getPayState() == null || payRecord.getPayState() != PayState.PAID.getCode()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单未支付，无法激活会员");
        }

        // SVC-038修复: 从 PayConfig 表读取 VIP 价格，不再硬编码
        BigDecimal[] vipPrices = payConfigService.getVipPrices();
        BigDecimal expectedPrice = vipPrices[vipType];

        // SVC-039修复: 金额校验改为精确匹配，超额支付时退款差额
        if (payRecord.getAmount() == null || payRecord.getAmount().compareTo(expectedPrice) < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "支付金额不匹配，" + getVipTypeName(vipType) + "需要" + expectedPrice + "元");
        }

        // 修复并发竞态: 使用CAS原子抢占支付订单，防止同一订单被重复使用激活VIP
        String claimMark = "CLAIMING_" + userId + "_" + System.currentTimeMillis();
        boolean claimed = payRecordService.claimIfUnused(orderNum, userId, claimMark);
        if (!claimed) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该支付订单已被使用或不存在，无法重复激活");
        }

        // 重新查询被抢占的支付记录
        payRecord = payRecordService.getByOrderNum(orderNum, userId);

        LocalDateTime now = LocalDateTime.now();

        // BUG-2修复: 先把该用户已过期但仍为 state=1 的记录 CAS 置 2。
        // 过期状态依赖定时任务刷新，若未及时刷新，insertIfNoActiveVip 的
        // NOT EXISTS(state=1) 条件会失败，导致用户付费后永远无法再次激活。
        baseMapper.update(null, new LambdaUpdateWrapper<Vip>()
                .eq(Vip::getUserId, userId)
                .eq(Vip::getState, 1)
                .isNotNull(Vip::getExpireTime)
                .lt(Vip::getExpireTime, now)
                .set(Vip::getState, 2)
                .set(Vip::getUpdateTime, now));

        LocalDateTime expireTime = switch (vipType) {
            case 1 -> now.plusMonths(1);    // 月卡
            case 2 -> now.plusMonths(3);    // 季卡
            case 3 -> now.plusYears(1);     // 年卡
            default -> now.plusMonths(1);
        };

        Vip vip = new Vip();
        vip.setId(IdUtils.generateOrderedId());
        vip.setUserId(userId);
        vip.setVipType(vipType);
        vip.setStartTime(now);
        vip.setExpireTime(expireTime);
        vip.setState(1); // 生效中
        vip.setCreateTime(now);
        vip.setUpdateTime(now);

        // SVC-015修复: 使用 CAS insertIfNoActiveVip 原子插入，防止并发重复激活
        // SQL: INSERT ... WHERE NOT EXISTS (SELECT 1 FROM bbs_vip WHERE userId = ? AND state = 1)
        int inserted = baseMapper.insertIfNoActiveVip(vip);
        Vip resultVip;
        if (inserted == 0) {
            // 审计P1-16修复(续费顺延): 已有生效会员不再报错——顺延expireTime并关联订单到现有会员。
            // 原实现付款已发生却激活失败("当前会员尚未过期")，用户必须走客服退款。
            // 乐观锁防并发续费丢延期: 以读到的 expireTime 为 CAS 条件，失败重读重试（最多3次）。
            boolean extended = false;
            Vip active = null;
            for (int attempt = 0; attempt < 3 && !extended; attempt++) {
                active = getOne(new LambdaQueryWrapper<Vip>()
                        .eq(Vip::getUserId, userId)
                        .eq(Vip::getState, 1)
                        .orderByDesc(Vip::getExpireTime)
                        .last("LIMIT 1"), false);
                if (active == null) {
                    break; // 并发下会员刚好过期/被吊销 → 放弃顺延，走下方回滚重试路径
                }
                LocalDateTime base = active.getExpireTime() != null && active.getExpireTime().isAfter(now)
                        ? active.getExpireTime() : now;
                LocalDateTime newExpire = switch (vipType) {
                    case 1 -> base.plusMonths(1);
                    case 2 -> base.plusMonths(3);
                    default -> base.plusYears(1);
                };
                extended = baseMapper.update(null, new LambdaUpdateWrapper<Vip>()
                        .eq(Vip::getId, active.getId())
                        .eq(Vip::getState, 1)
                        .eq(Vip::getExpireTime, active.getExpireTime())
                        .set(Vip::getExpireTime, newExpire)
                        .set(Vip::getVipType, vipType)
                        .set(Vip::getUpdateTime, now)) > 0;
                if (extended) {
                    active.setExpireTime(newExpire);
                    active.setVipType(vipType);
                }
            }
            if (!extended || active == null) {
                // 回滚抢占标记并提示重试（保持原"激活失败回滚关联"语义）
                payRecord.setRelatedId(null);
                payRecord.setUpdateTime(LocalDateTime.now());
                payRecordService.saveRelatedId(payRecord);
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "会员状态已变化，续费失败，请重试");
            }
            // 关联支付订单到现有会员（退款归属判定依赖该关联）
            payRecord.setRelatedId(active.getId());
            payRecord.setUpdateTime(LocalDateTime.now());
            payRecordService.saveRelatedId(payRecord);
            resultVip = active;
        } else {
            // 标记支付订单已被使用
            payRecord.setRelatedId(vip.getId());
            payRecord.setUpdateTime(LocalDateTime.now());
            payRecordService.saveRelatedId(payRecord);
            resultVip = vip;
        }

        // SVC-039修复: 超额支付退款差额
        if (payRecord.getAmount().compareTo(expectedPrice) > 0) {
            BigDecimal difference = payRecord.getAmount().subtract(expectedPrice);
            log.info("VIP超额支付退款: userId={}, orderNum={}, paid={}, expected={}, refund={}",
                    userId, orderNum, payRecord.getAmount(), expectedPrice, difference);
            try {
                int refundResult = paymentService.refundWithOrderNum(difference, orderNum);
                if (refundResult == 1) {
                    log.info("VIP超额支付退款成功: userId={}, orderNum={}, refund={}", userId, orderNum, difference);
                } else {
                    log.warn("VIP超额支付退款失败: userId={}, orderNum={}, refund={}, result={}",
                            userId, orderNum, difference, refundResult);
                }
            } catch (Exception e) {
                log.error("VIP超额支付退款异常(需人工退款): userId={}, orderNum={}, refund={}, err={}",
                        userId, orderNum, difference, e.getMessage(), e);
            }
        }

        log.info("会员激活成功: userId={}, vipType={}, orderNum={}, expireTime={}, renewed={}",
                userId, vipType, orderNum, resultVip.getExpireTime(), resultVip != vip);
        return resultVip;
    }

    private String getVipTypeName(int vipType) {
        return switch (vipType) {
            case 1 -> "月卡";
            case 2 -> "季卡";
            case 3 -> "年卡";
            default -> "未知";
        };
    }

    /**
     * V8-R1修复(dim-offensive A-1, P0): 退款管线权益回收。
     * 查询该用户当前有效会员（state=1 且 expireTime 未到 — VIP 到期时间是按天/月的 DATETIME，
     * 非纯日期，故用 expireTime &gt; now 精确判定），命中即 CAS 吊销 state 1→3(已退款)。
     * <p>
     * CAS 条件附 state=1 守卫：与定时任务 expireAllExpiredVips（state 1→2）及管理端操作并发时，
     * 未命中即返回 false，由调用方拒绝退款 — 宁可拒退不可"钱退了权益还在"。
     */
    @Override
    public boolean revokeVipForRefund(String userId, String orderVipId) {
        if (!StringUtils.hasText(userId)) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        Vip vip = getOne(new LambdaQueryWrapper<Vip>()
                .eq(Vip::getUserId, userId)
                .eq(Vip::getState, STATE_ACTIVE)
                .gt(Vip::getExpireTime, now)
                .orderByDesc(Vip::getCreateTime)
                .last("LIMIT 1"), false);
        if (vip == null) {
            log.info("VIP退款吊销: 未找到当前有效会员, userId={}", userId);
            return false;
        }
        // 审计P1-16修复(退款归属): 退款订单关联的会员不是当前生效会员——用户已用后续订单续费，
        // 现有权益由其他订单支撑，退款只退该笔资金、不回收现有权益（原实现按 userId 无差别吊销，
        // 续费后再退旧单会误伤在期会员）。relatedId 为空的历史单保持原行为。
        if (StringUtils.hasText(orderVipId) && !orderVipId.equals(vip.getId())) {
            log.info("VIP退款吊销跳过(退款订单非当前会员来源): userId={}, orderVipId={}, currentVipId={}",
                    userId, orderVipId, vip.getId());
            return true;
        }
        boolean revoked = update(new LambdaUpdateWrapper<Vip>()
                .eq(Vip::getId, vip.getId())
                .eq(Vip::getState, STATE_ACTIVE)
                .set(Vip::getState, STATE_REFUNDED)
                .set(Vip::getUpdateTime, LocalDateTime.now()));
        if (!revoked) {
            log.warn("VIP退款吊销CAS未命中(并发变动，按无有效会员处理): userId={}, vipId={}", userId, vip.getId());
        } else {
            log.info("VIP退款吊销成功(权益已回收): userId={}, vipId={}, orderNum级联由退款管线记录", userId, vip.getId());
        }
        return revoked;
    }

    /**
     * V8-R1配套: 退款异步失败时恢复被吊销的会员。仅处理 state=3 的记录（幂等 —
     * 重复回调/其他流水已恢复时直接返回 true）。恢复目标态：
     * 存在其他生效会员或已过 expireTime → state=2(已过期)；否则 → state=1(生效中)。
     */
    @Override
    public boolean restoreVipRevokedForRefund(String vipId) {
        if (!StringUtils.hasText(vipId)) {
            return false;
        }
        Vip vip = getById(vipId);
        if (vip == null || !Integer.valueOf(STATE_REFUNDED).equals(vip.getState())) {
            // 记录不存在或不是本退款流程吊销的终态 — 无需恢复，按幂等成功处理
            return true;
        }
        LocalDateTime now = LocalDateTime.now();
        boolean hasOtherActive = count(new LambdaQueryWrapper<Vip>()
                .eq(Vip::getUserId, vip.getUserId())
                .eq(Vip::getState, STATE_ACTIVE)
                .ne(Vip::getId, vipId)) > 0;
        boolean expired = hasOtherActive
                || vip.getExpireTime() == null || !vip.getExpireTime().isAfter(now);
        boolean restored = update(new LambdaUpdateWrapper<Vip>()
                .eq(Vip::getId, vipId)
                .eq(Vip::getState, STATE_REFUNDED)
                .set(Vip::getState, expired ? STATE_EXPIRED : STATE_ACTIVE)
                .set(Vip::getUpdateTime, now));
        if (restored) {
            log.info("VIP退款失败恢复: vipId={}, userId={}, targetState={}", vipId, vip.getUserId(),
                    expired ? STATE_EXPIRED : STATE_ACTIVE);
        } else {
            log.warn("VIP退款失败恢复CAS未命中(已被其他流水处理): vipId={}", vipId);
        }
        return restored;
    }
}
