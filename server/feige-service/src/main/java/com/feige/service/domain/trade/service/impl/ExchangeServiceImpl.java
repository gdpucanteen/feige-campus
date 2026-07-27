package com.feige.service.domain.trade.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.trade.entity.ExchangeItem;
import com.feige.service.domain.trade.entity.ExchangeRecord;
import com.feige.service.domain.trade.mapper.ExchangeItemMapper;
import com.feige.service.domain.trade.mapper.ExchangeRecordMapper;
import com.feige.service.domain.trade.service.ExchangeService;
import com.feige.service.domain.social.service.ScoreRecordService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 积分兑换服务实现
 * 重构: 将 ExchangeController 中的全部业务逻辑下沉至此
 *
 * 核心流程: 兑换(redeem)
 * 1. 校验商品存在且上架
 * 2. 校验库存 > 0
 * 3. 校验用户兑换次数 < limitPerUser
 * 4. CAS原子扣减库存 (WHERE stock > 0)
 * 5. 扣减积分 (ScoreRecordService.redeemScore)
 * 6. 写兑换记录
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExchangeServiceImpl extends ServiceImpl<ExchangeItemMapper, ExchangeItem> implements ExchangeService {

    private final ExchangeItemMapper exchangeItemMapper;
    private final ExchangeRecordMapper exchangeRecordMapper;
    private final ScoreRecordService scoreRecordService;

    @Override
    public Page<ExchangeItem> pageActiveItems(int page, int pageSize) {
        return exchangeItemMapper.selectPage(
                new Page<>(page, pageSize),
                new LambdaQueryWrapper<ExchangeItem>()
                        .eq(ExchangeItem::getIsActive, 1)
                        .orderByDesc(ExchangeItem::getCreateTime));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ExchangeRecord redeem(String userId, Long itemId) {
        // 1. 校验商品
        ExchangeItem item = exchangeItemMapper.selectById(itemId);
        if (item == null || (item.getIsActive() == null || item.getIsActive() != 1)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在或已下架");
        }
        if (item.getStock() == null || item.getStock() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "库存不足");
        }

        // 2. 校验用户兑换次数限制
        Long userExchangedCount = exchangeRecordMapper.selectCount(
                new LambdaQueryWrapper<ExchangeRecord>()
                        .eq(ExchangeRecord::getUserId, userId)
                        .eq(ExchangeRecord::getItemId, itemId)
                        .eq(ExchangeRecord::getStatus, "completed"));
        if (item.getLimitPerUser() != null && userExchangedCount >= item.getLimitPerUser()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已达到兑换上限");
        }

        // 3. 校验积分配置
        if (item.getPointsRequired() == null || item.getPointsRequired() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "商品积分配置异常");
        }

        // 4. CAS原子扣减库存
        int affected = exchangeItemMapper.update(null,
                new LambdaUpdateWrapper<ExchangeItem>()
                        .eq(ExchangeItem::getId, itemId)
                        .gt(ExchangeItem::getStock, 0)
                        .setSql("stock = stock - 1"));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "库存不足（并发兑换失败）");
        }

        // 5. 扣减积分
        scoreRecordService.redeemScore(userId, item.getPointsRequired(),
                "兑换商品: " + item.getName());

        // 6. 写兑换记录
        ExchangeRecord record = new ExchangeRecord();
        record.setUserId(userId);
        record.setItemId(itemId);
        record.setPointsSpent(item.getPointsRequired());
        record.setStatus("completed");
        record.setCreateTime(LocalDateTime.now());
        exchangeRecordMapper.insert(record);

        log.info("兑换成功: userId={}, itemId={}, points={}", userId, itemId, item.getPointsRequired());
        return record;
    }

    @Override
    public Page<ExchangeRecord> pageUserRecords(int page, int pageSize, String userId) {
        return exchangeRecordMapper.selectPage(
                new Page<>(page, pageSize),
                new LambdaQueryWrapper<ExchangeRecord>()
                        .eq(ExchangeRecord::getUserId, userId)
                        .orderByDesc(ExchangeRecord::getCreateTime));
    }

    // ============ Admin ============

    @Override
    public Page<ExchangeItem> adminPageItems(int page, int pageSize) {
        return exchangeItemMapper.selectPage(
                new Page<>(page, pageSize),
                new LambdaQueryWrapper<ExchangeItem>()
                        .orderByDesc(ExchangeItem::getCreateTime));
    }

    @Override
    public ExchangeItem adminCreateItem(ExchangeItem item) {
        if (item.getStock() == null) item.setStock(0);
        if (item.getIsActive() == null) item.setIsActive(1);
        if (item.getLimitPerUser() == null) item.setLimitPerUser(1);
        item.setCreateTime(LocalDateTime.now());
        item.setUpdateTime(LocalDateTime.now());
        exchangeItemMapper.insert(item);
        log.info("创建兑换商品: id={}, name={}", item.getId(), item.getName());
        return item;
    }

    @Override
    public void adminUpdateItem(Long id, ExchangeItem item) {
        item.setId(id);
        item.setUpdateTime(LocalDateTime.now());
        exchangeItemMapper.updateById(item);
    }

    @Override
    public String adminToggleItem(Long id) {
        ExchangeItem item = exchangeItemMapper.selectById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        int currentActive = item.getIsActive() != null ? item.getIsActive() : 0;
        int newActive = currentActive == 1 ? 0 : 1;
        int affected = exchangeItemMapper.update(null,
                new LambdaUpdateWrapper<ExchangeItem>()
                        .eq(ExchangeItem::getId, id)
                        .eq(ExchangeItem::getIsActive, currentActive)
                        .set(ExchangeItem::getIsActive, newActive)
                        .set(ExchangeItem::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "操作失败，请刷新后重试");
        }
        return newActive == 1 ? "已上架" : "已下架";
    }

    @Override
    public void adminDeleteItem(Long id) {
        exchangeItemMapper.deleteById(id);
    }

    @Override
    public Page<ExchangeRecord> adminPageRecords(int page, int pageSize) {
        return exchangeRecordMapper.selectPage(
                new Page<>(page, pageSize),
                new LambdaQueryWrapper<ExchangeRecord>()
                        .orderByDesc(ExchangeRecord::getCreateTime));
    }
}
