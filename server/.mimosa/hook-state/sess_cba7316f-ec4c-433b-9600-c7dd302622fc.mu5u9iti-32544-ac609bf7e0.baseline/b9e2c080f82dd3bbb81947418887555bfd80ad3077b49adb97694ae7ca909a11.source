package com.feige.service.domain.errand.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.mapper.ErrandRiderMapper;
import com.feige.service.domain.errand.service.ErrandRiderService;
import com.feige.common.utils.IdUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 跑腿骑手Service实现
 */
@Slf4j
@Service
public class ErrandRiderServiceImpl extends ServiceImpl<ErrandRiderMapper, ErrandRider> implements ErrandRiderService {

    /**
     * P0-3: 通知生产者 — 骑手审核结果通知。
     * 字段注入保持与既有测试构造方式兼容（ErrandRiderServiceUnitTest 直接 new 本类）。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.mq.MessageProducer messageProducer;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ErrandRider applyRider(ErrandRider rider, String userId) {
        // 检查是否已申请
        ErrandRider existing = getRiderByUserId(userId);
        if (existing != null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "您已提交过骑手申请");
        }
        rider.setId(IdUtils.generateOrderedId());
        rider.setUserId(userId);
        rider.setAuditState(0); // 待审核
        rider.setBalance(BigDecimal.ZERO);
        rider.setTotalIncome(BigDecimal.ZERO);
        rider.setTotalOrders(0);
        rider.setRating(5.0);
        rider.setIsBanned(0);
        rider.setCreateTime(LocalDateTime.now());
        rider.setUpdateTime(LocalDateTime.now());
        save(rider);
        log.info("骑手申请: riderId={}, userId={}", rider.getId(), userId);
        return rider;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void auditRider(String riderId, int auditState, String reason) {
        // Bug#22修复: 校验auditState合法性，仅允许 1=通过 2=拒绝
        if (auditState != 1 && auditState != 2) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "审核状态不合法（仅支持 1=通过 2=拒绝）");
        }
        ErrandRider rider = getById(riderId);
        if (rider == null) throw new BusinessException(ErrorCode.NOT_FOUND, "骑手申请不存在");
        if (rider.getAuditState() == null || rider.getAuditState() != 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该申请已审核");
        }
        // Bug#95修复: 使用LambdaUpdateWrapper只更新目标字段，防止read-modify-write并发覆盖balance等字段
        baseMapper.update(null, new LambdaUpdateWrapper<ErrandRider>()
                .eq(ErrandRider::getId, riderId)
                .eq(ErrandRider::getAuditState, 0)
                .set(ErrandRider::getAuditState, auditState)
                .set(ErrandRider::getUpdateTime, LocalDateTime.now()));
        // P0-3: 审核结果通知骑手（失败不影响审核主流程）
        sendRiderAuditNotification(rider, auditState);
        log.info("骑手审核: riderId={}, auditState={}, reason={}", riderId, auditState, reason);
    }

    /**
     * P0-3: 骑手审核结果通知 — 走既有 MQ 通知管线（Remind 落库 + WS 推送 + 微信订阅消息）
     */
    private void sendRiderAuditNotification(ErrandRider rider, int auditState) {
        if (rider == null || !org.springframework.util.StringUtils.hasText(rider.getUserId()) || messageProducer == null) {
            return;
        }
        try {
            boolean approved = auditState == 1;
            messageProducer.sendNotification(com.feige.service.mq.NotificationMessage.builder()
                    .type(com.feige.service.mq.NotificationMessage.NotificationType.ERRAND)
                    .toUserId(rider.getUserId())
                    .title(approved ? "骑手认证审核通过" : "骑手认证审核未通过")
                    .content(approved ? "恭喜！您的骑手认证已通过审核，现在可以在跑腿大厅接单啦"
                            : "很遗憾，您的骑手认证审核未通过。如有疑问请联系客服")
                    .bizId(rider.getId())
                    .build());
        } catch (Exception e) {
            log.warn("骑手审核通知发送失败: riderId={}, err={}", rider.getId(), e.getMessage());
        }
    }

    @Override
    public ErrandRider getRiderByUserId(String userId) {
        return getOne(new LambdaQueryWrapper<ErrandRider>()
                .eq(ErrandRider::getUserId, userId), false);
    }

    @Override
    public Page<ErrandRider> pageRiders(int page, int pageSize, Integer schoolId, Integer auditState, Integer isBanned) {
        LambdaQueryWrapper<ErrandRider> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) wrapper.eq(ErrandRider::getSchoolId, schoolId);
        if (auditState != null) wrapper.eq(ErrandRider::getAuditState, auditState);
        if (isBanned != null) wrapper.eq(ErrandRider::getIsBanned, isBanned);
        wrapper.orderByDesc(ErrandRider::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void toggleBan(String riderId) {
        // 修复Bug#26: 改为纯CAS原子切换，消除read-modify-write竞态
        // SQL: UPDATE ... SET is_banned = IF(is_banned = 0, 1, 0) WHERE id = ?
        ErrandRider rider = getById(riderId);
        if (rider == null) throw new BusinessException(ErrorCode.NOT_FOUND, "骑手不存在");
        int currentBanned = rider.getIsBanned() != null ? rider.getIsBanned() : 0;
        int newBanned = currentBanned == 0 ? 1 : 0;
        // CAS: 仅当is_banned仍为当前值时才更新，防止并发toggle互相覆盖
        // Bug#94修复: IService.update(Wrapper)返回boolean而非int，改用baseMapper.update获取影响行数
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandRider>()
                .eq(ErrandRider::getId, riderId)
                .eq(ErrandRider::getIsBanned, currentBanned)
                .set(ErrandRider::getIsBanned, newBanned)
                .set(ErrandRider::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "骑手状态已变更，请刷新后重试");
        }
        log.info("骑手封禁切换: riderId={}, isBanned={}", riderId, newBanned);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateRating(String riderId, double rating) {
        // 修复并发Bug: 使用悲观锁 FOR UPDATE 防止 read-modify-write 丢失更新
        ErrandRider rider = getOne(new LambdaQueryWrapper<ErrandRider>()
                .eq(ErrandRider::getId, riderId)
                .last("LIMIT 1 FOR UPDATE"), false);
        if (rider == null) return;
        int totalOrders = rider.getTotalOrders() != null ? rider.getTotalOrders() : 0;
        double oldRating = rider.getRating() != null ? rider.getRating() : 5.0;
        // BUG-9修复: totalOrders 已由 WalletServiceImpl.addIncome 原子递增（含当前这一单），
        // oldRating 实际只覆盖 totalOrders-1 单 — 权重用 (totalOrders-1)、分母用 totalOrders，
        // 消除旧公式 (oldRating*totalOrders + rating)/(totalOrders+1) 的 off-by-one
        int ratedOrders = Math.max(totalOrders - 1, 0);
        int denominator = Math.max(totalOrders, 1);
        double newRating = (oldRating * ratedOrders + rating) / denominator;

        // Bug修复: totalOrders已由WalletServiceImpl.addIncome原子递增，此处不再重复+1
        // 仅更新评分，避免双计数
        update(new LambdaUpdateWrapper<ErrandRider>()
                .eq(ErrandRider::getId, riderId)
                .set(ErrandRider::getRating, Math.round(newRating * 100) / 100.0)
                .set(ErrandRider::getUpdateTime, LocalDateTime.now()));
    }
}
