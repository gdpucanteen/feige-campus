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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.Collections;

/**
 * 积分兑换服务实现
 * 重构: 将 ExchangeController 中的全部业务逻辑下沉至此
 *
 * 核心流程: 兑换(redeem)
 * 1. 校验商品存在且上架
 * 2. 校验库存 > 0
 * 3. 校验用户兑换次数 < limitPerUser
 * 4. CAS原子扣减库存 (WHERE stock > 0)
 * 5. 同步事务内扣减积分 — P1修复: 从异步事件改为同步调用，确保同一事务一致性
 * 6. 写兑换记录
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExchangeServiceImpl extends ServiceImpl<ExchangeItemMapper, ExchangeItem> implements ExchangeService {

    private final ExchangeItemMapper exchangeItemMapper;
    private final ExchangeRecordMapper exchangeRecordMapper;
    // P1修复: 直接依赖 ScoreRecordService，同步事务内扣减积分，不再使用异步事件
    private final com.feige.service.domain.social.service.ScoreRecordService scoreRecordService;
    // BUG-8修复: Redis Lua 原子限购计数
    private final StringRedisTemplate redisTemplate;

    /**
     * BUG-8修复: 兑换限购原子占位 Lua 脚本
     * KEYS[1]=限额计数key; ARGV[1]=DB已完成次数(下限自愈值), ARGV[2]=limitPerUser, ARGV[3]=TTL秒
     * 逻辑: current = max(redis当前值, DB完成次数) → current+1 > limit 则拒绝(-1)，否则原子+1并续期
     * DB 下限用于 Redis 键丢失/过期后自愈，并发请求在同一 Lua 中串行判定，消除 count-then-act TOCTOU
     */
    private static final String QUOTA_RESERVE_LUA =
        "local current = tonumber(redis.call('GET', KEYS[1]) or '0') " +
        "local floor = tonumber(ARGV[1]) " +
        "if current < floor then current = floor end " +
        "if current + 1 > tonumber(ARGV[2]) then return -1 end " +
        "redis.call('SET', KEYS[1], tostring(current + 1), 'EX', tonumber(ARGV[3])) " +
        "return current + 1";

    /**
     * BUG-8修复: 事务回滚时归还占位名额（下限0防负数），与 WalletServiceImpl 提现限额回滚同模式
     */
    private static final String QUOTA_ROLLBACK_LUA =
        "local current = tonumber(redis.call('GET', KEYS[1]) or '0') " +
        "local newVal = math.max(0, current - 1) " +
        "redis.call('SET', KEYS[1], tostring(newVal)) " +
        "return newVal";

    private static final String QUOTA_KEY_PREFIX = "feige:exchange:limit:";
    private static final String QUOTA_KEY_TTL_SECONDS = "2592000"; // 30天

    @Override
    public Page<ExchangeItem> pageActiveItems(int page, int pageSize, Integer schoolId) {
        // SVC-030修复: 添加schoolId过滤，防止跨校数据泄露
        LambdaQueryWrapper<ExchangeItem> wrapper = new LambdaQueryWrapper<ExchangeItem>()
                .eq(ExchangeItem::getIsActive, 1);
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(ExchangeItem::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(ExchangeItem::getCreateTime);
        return exchangeItemMapper.selectPage(new Page<>(page, pageSize), wrapper);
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

        // 2. 校验用户兑换次数限制（DB 快路径 — 命中直接拒绝；未命中不作为占位依据）
        Long userExchangedCount = exchangeRecordMapper.selectCount(
                new LambdaQueryWrapper<ExchangeRecord>()
                        .eq(ExchangeRecord::getUserId, userId)
                        .eq(ExchangeRecord::getItemId, itemId)
                        .eq(ExchangeRecord::getStatus, "completed"));
        if (item.getLimitPerUser() != null && userExchangedCount >= item.getLimitPerUser()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已达到兑换上限");
        }
        // BUG-8修复: 限购名额原子占位 — 原 count-then-act 在并发下同一用户可全部通过校验突破 limitPerUser；
        // 改为 Redis Lua 原子"检查+自增"占位（并发请求在 Lua 内串行判定），事务回滚时归还名额
        if (item.getLimitPerUser() != null) {
            reserveExchangeQuota(userId, itemId, userExchangedCount.intValue(), item.getLimitPerUser());
        }

        // 3. 校验积分配置
        if (item.getPointsRequired() == null || item.getPointsRequired() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "商品积分配置异常");
        }

        // BUG-P2-19修复: CAS扣减库存前先校验用户积分余额，积分不足直接拒绝
        // SVC-EXC-01说明: 此预校验与 redeemScore 之间存在 TOCTOU 窗口，
        // 但 redeemScore 内部使用 CAS (ge(scores, points)) 原子扣减，不会超扣
        int userScore = scoreRecordService.getUserScore(userId);
        if (userScore < item.getPointsRequired()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "积分不足，当前积分: " + userScore + "，需要: " + item.getPointsRequired());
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

        // 5. P1修复: 同步事务内扣减积分（而非异步事件），确保库存和积分在同一事务内一致
        // 如果积分扣减失败，库存CAS也会回滚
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

    /**
     * BUG-8修复: Redis Lua 原子占位限购名额
     * 并发下同一 Lua 脚本内串行"检查+自增"，超出 limitPerUser 立即拒绝；
     * 占位成功后注册事务同步 — 事务回滚(库存/积分/记录任一失败)时自动归还名额
     */
    private void reserveExchangeQuota(String userId, Long itemId, int dbCompletedCount, int limitPerUser) {
        String quotaKey = QUOTA_KEY_PREFIX + itemId + ":" + userId;
        Long result;
        try {
            result = redisTemplate.execute(
                    new DefaultRedisScript<>(QUOTA_RESERVE_LUA, Long.class),
                    Collections.singletonList(quotaKey),
                    String.valueOf(Math.max(dbCompletedCount, 0)),
                    String.valueOf(limitPerUser),
                    QUOTA_KEY_TTL_SECONDS);
        } catch (Exception e) {
            // 限购是资金相关约束，Redis 不可用时失败关闭（拒绝兑换），防止超发
            log.error("兑换限购占位 Redis 不可用: userId={}, itemId={}", userId, itemId, e);
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "兑换服务繁忙，请稍后重试");
        }
        if (result == null) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "兑换服务繁忙，请稍后重试");
        }
        if (result < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已达到兑换上限");
        }
        // 事务回滚补偿: 兑换失败(库存CAS失败/积分扣减失败/记录落库失败)时递减占位计数
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != TransactionSynchronization.STATUS_ROLLED_BACK) {
                        return;
                    }
                    try {
                        redisTemplate.execute(new DefaultRedisScript<>(QUOTA_ROLLBACK_LUA, Long.class),
                                Collections.singletonList(quotaKey));
                    } catch (Exception ex) {
                        log.error("兑换限购名额回滚归还失败(需人工核对): key={}", quotaKey, ex);
                    }
                }
            });
        }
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
        // SVC-EXCHANGE-03修复: 校验 pointsRequired 必须 > 0，防止管理员误设为 0 或负数
        if (item.getPointsRequired() == null || item.getPointsRequired() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "兑换所需积分必须大于0");
        }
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
        // SVC-EXCHANGE-02修复: 校验 stock 不能为负数
        if (item.getStock() != null && item.getStock() < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "库存不能为负数");
        }
        // Bug #214修复: adminUpdateItem中也校验pointsRequired不能为0或负数
        if (item.getPointsRequired() != null && item.getPointsRequired() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "兑换所需积分必须大于0");
        }
        // SVC-EXCHANGE-02修复: 使用 LambdaUpdateWrapper 只更新允许的字段，防止 Mass Assignment
        exchangeItemMapper.update(null, new LambdaUpdateWrapper<ExchangeItem>()
                .eq(ExchangeItem::getId, id)
                .set(item.getName() != null, ExchangeItem::getName, item.getName())
                .set(item.getDescription() != null, ExchangeItem::getDescription, item.getDescription())
                .set(item.getStock() != null, ExchangeItem::getStock, item.getStock())
                .set(item.getPointsRequired() != null, ExchangeItem::getPointsRequired, item.getPointsRequired())
                .set(item.getIsActive() != null, ExchangeItem::getIsActive, item.getIsActive())
                .set(item.getLimitPerUser() != null, ExchangeItem::getLimitPerUser, item.getLimitPerUser())
                .set(item.getImageUrl() != null, ExchangeItem::getImageUrl, item.getImageUrl())
                .set(ExchangeItem::getUpdateTime, LocalDateTime.now()));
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
        // SVC-031修复: 改为逻辑删除，避免物理删除导致兑换记录悬空引用
        ExchangeItem item = exchangeItemMapper.selectById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        int affected = exchangeItemMapper.update(null,
                new LambdaUpdateWrapper<ExchangeItem>()
                        .eq(ExchangeItem::getId, id)
                        .eq(ExchangeItem::getIsActive, item.getIsActive())
                        .set(ExchangeItem::getIsActive, 0)
                        .set(ExchangeItem::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "操作失败，请刷新后重试");
        }
        log.info("兑换商品逻辑删除(下架): id={}, name={}", id, item.getName());
    }

    @Override
    public Page<ExchangeRecord> adminPageRecords(int page, int pageSize) {
        return exchangeRecordMapper.selectPage(
                new Page<>(page, pageSize),
                new LambdaQueryWrapper<ExchangeRecord>()
                        .orderByDesc(ExchangeRecord::getCreateTime));
    }
}
