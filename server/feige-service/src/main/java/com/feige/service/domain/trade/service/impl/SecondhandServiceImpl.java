package com.feige.service.domain.trade.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.enums.SecondhandStatus;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import org.springframework.transaction.annotation.Transactional;
import com.feige.service.domain.trade.mapper.SecondhandMapper;
import com.feige.service.domain.trade.service.SecondhandService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 二手交易订单服务实现
 * 对齐旧系统 SecondHandOrderService 的业务逻辑
 *
 * Bug Fix: 完全重写以适配 bbs_second_hand_order 表结构
 *          旧代码错误使用了不存在的字段(title/description/price/category等)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SecondhandServiceImpl extends ServiceImpl<SecondhandMapper, Secondhand> implements SecondhandService {

    private final StringRedisTemplate redisTemplate;
    private final WalletService walletService;
    // P1-T1.6: 放款失败落补偿表
    private final PaymentCompensationService paymentCompensationService;

    @Override
    public Page<Secondhand> pageSecondhand(int page, int size, Integer schoolId,
                                            String keyword, String orderKind, String sort) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getOrderState, 0); // 待接单
        // Bug修复: 移除无意义的readNum查询条件（旧系统没有is_public字段，orderState=0即可筛选）

        // SVC-022/SEC-014修复: schoolId>0时才过滤，schoolId=0不过滤避免跨校泄露
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(Secondhand::getSchoolId, schoolId);
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.like(Secondhand::getOrderTitle, keyword);
        }
        if (StringUtils.hasText(orderKind)) {
            wrapper.eq(Secondhand::getOrderKind, orderKind);
        }

        // 排序
        if ("price_asc".equals(sort)) {
            wrapper.orderByAsc(Secondhand::getOrderCost);
        } else if ("price_desc".equals(sort)) {
            wrapper.orderByDesc(Secondhand::getOrderCost);
        } else {
            wrapper.orderByDesc(Secondhand::getCreateTime);
        }

        return page(new Page<>(page, size), wrapper);
    }

    @Override
    public Secondhand getSecondhandDetail(String id) {
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手订单不存在");
        }
        return item;
    }

    @Override
    public Secondhand publishSecondhand(PublishCommand cmd) {
        if (!StringUtils.hasText(cmd.orderTitle())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单标题不能为空");
        }
        if (cmd.orderCost() == null || cmd.orderCost().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单费用必须大于0");
        }

        Secondhand item = new Secondhand();
        item.setId(IdUtils.generateId());
        item.setPublisherId(cmd.publisherId());
        item.setSchoolId(cmd.schoolId());
        item.setOrderTitle(cmd.orderTitle());
        item.setOrderContent(cmd.orderContent());
        item.setOrderStartPlace(cmd.orderStartPlace());
        item.setOrderEndPlace(cmd.orderEndPlace());
        item.setOrderCode(cmd.orderCode());
        item.setOrderContact(cmd.orderContact());
        item.setOrderImg(cmd.orderImg());
        item.setOrderRemark(cmd.orderRemark());
        item.setOrderCost(cmd.orderCost());
        item.setOrderKind(cmd.orderKind());
        item.setOrderState(0); // 待接单
        item.setRealReadNum(0);
        item.setReadNum(0);
        item.setOrderDeadline(cmd.orderDeadline());
        item.setCreateTime(LocalDateTime.now());
        item.setUpdateTime(LocalDateTime.now());

        save(item);
        log.info("二手订单发布成功: id={}, publisherId={}, title={}", item.getId(), cmd.publisherId(), cmd.orderTitle());
        return item;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(String id, int status, String userId) {
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手订单不存在");
        }
        if (!java.util.Objects.equals(item.getPublisherId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作他人订单");
        }

        // 修复 Bug-C4: 状态机校验 — 只允许合法的状态转换
        int currentState = item.getOrderState();
        validateStatusTransition(currentState, status);

        // 修复Bug#42: 使用CAS原子UPDATE防止并发状态覆盖
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, id)
                        .eq(Secondhand::getOrderState, currentState)
                        .set(Secondhand::getOrderState, status)
                        .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单状态已变更，请刷新后重试");
        }
        // BUG-P1-13: 当状态变更为已售(2)时，初始化担保交易状态为待确认(0)
        if (status == 2) {
            // P1修复: 补充 escrowState 守卫条件，仅当 escrowState 为 null 时才初始化
            // 防止覆盖已确认(1)或已退款(2)的终态
            boolean escrowInit = update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                    .eq(Secondhand::getId, id)
                    .eq(Secondhand::getOrderState, 2)
                    .isNull(Secondhand::getEscrowState)
                    .set(Secondhand::getEscrowState, 0)
                    .set(Secondhand::getFinishTime, LocalDateTime.now()));
            if (escrowInit) {
                log.info("二手交易担保交易初始化: id={}, sellerId={}", id, item.getPublisherId());
            } else {
                // escrowState 已有值（重入或异常），不覆盖
                log.warn("二手交易担保交易已存在escrowState，跳过初始化: id={}, currentEscrowState={}", id, item.getEscrowState());
            }
        }
        log.info("二手订单状态更新: id={}, {}->{}, userId={}", id, currentState, status, userId);
    }

    /**
     * 二手交易状态机校验
     * ON_SALE(0) → RESERVED(1), SOLD(2), REMOVED(3)
     * RESERVED(1) → SOLD(2), ON_SALE(0)
     * SOLD(2) → (终态，不可变更)
     * REMOVED(3) → ON_SALE(0) (可重新上架)
     */
    private void validateStatusTransition(int from, int to) {
        // 验证目标状态合法
        SecondhandStatus targetStatus = SecondhandStatus.fromCode(to);
        if (targetStatus.getCode() != to) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "无效的状态码: " + to);
        }

        // 相同状态无需转换
        if (from == to) return;

        boolean valid = switch (from) {
            case 0 -> to == 1 || to == 2 || to == 3; // ON_SALE → RESERVED/SOLD/REMOVED
            case 1 -> to == 0 || to == 2;            // RESERVED → ON_SALE/SOLD
            case 2 -> false;                          // SOLD → 终态
            case 3 -> to == 0;                        // REMOVED → ON_SALE
            default -> false;
        };

        if (!valid) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "非法状态转换: " + SecondhandStatus.fromCode(from).getDesc() 
                    + " → " + targetStatus.getDesc());
        }
    }

    @Override
    public void incrementViewCount(String id) {
        // BUG-P2-17修复: Redis key 追加 schoolId，防止不同学校间浏览量混在一起
        Secondhand item = getById(id);
        if (item == null) {
            return;
        }
        Integer schoolId = item.getSchoolId() != null ? item.getSchoolId() : 0;
        String viewKey = "feige:secondhand:views:" + schoolId + ":" + id;
        Long count = redisTemplate.opsForValue().increment(viewKey);
        // SVC-042修复: 仅在首次创建key时设置TTL，不每次重置
        if (count != null && count == 1) {
            redisTemplate.expire(viewKey, Duration.ofDays(7));
        }
        // 修复Bug#41: 每10次浏览同步到DB，避免阅读量仅存Redis丢失
        // Bug修复: 使用COALESCE防止NULL+10=NULL（旧记录read_num可能为NULL）
        if (count != null && count % 10 == 0) {
            update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                    .eq(Secondhand::getId, id)
                    .setSql("read_num = COALESCE(read_num, 0) + 10"));
        }
    }

    @Override
    public Page<Secondhand> pageUserSecondhand(int page, int size, String userId, int status) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getPublisherId, userId);
        if (status >= 0) {
            wrapper.eq(Secondhand::getOrderState, status);
        }
        wrapper.orderByDesc(Secondhand::getCreateTime);
        return page(new Page<>(page, size), wrapper);
    }

    /**
     * T3.6: 买家创建二手订单（下单）
     * 金额服务端取 Secondhand.orderCost，客户端不可控。
     * 幂等: 同一商品同一买家已有待支付订单时直接返回已有订单。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Secondhand createOrder(String itemId, String buyerId) {
        Secondhand item = getById(itemId);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手商品不存在");
        }
        // 不能购买自己的商品
        if (java.util.Objects.equals(item.getPublisherId(), buyerId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不能购买自己的商品");
        }
        // 幂等: 同一买家已有待支付订单(orderState=1)时直接返回
        if (item.getOrderState() == 1 && java.util.Objects.equals(item.getApplicantId(), buyerId)) {
            log.info("二手下单幂等返回: itemId={}, buyerId={}", itemId, buyerId);
            return item;
        }
        // 商品必须在售(orderState=0)才可下单
        if (item.getOrderState() != 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该商品已被预订或已售出");
        }
        // CAS 原子更新: orderState 0→1，设置买家与开始时间
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, itemId)
                        .eq(Secondhand::getOrderState, 0)
                        .set(Secondhand::getOrderState, 1)
                        .set(Secondhand::getApplicantId, buyerId)
                        .set(Secondhand::getStartTime, LocalDateTime.now())
                        .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            // 并发下单失败
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "商品已被其他用户抢购，请刷新后重试");
        }
        // 重新查询返回最新状态（含服务端金额）
        Secondhand updated = getById(itemId);
        log.info("二手下单成功: itemId={}, buyerId={}, amount={}", itemId, buyerId, updated.getOrderCost());
        return updated;
    }

    /**
     * BUG-P1-13: 买家确认收货，触发担保交易打款给卖家
     * escrowState: 0=待确认 → 1=已确认(打款卖家) / 2=已退款
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirmReceipt(String id, String userId) {
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手订单不存在");
        }
        // 仅买家(applicantId)可确认收货
        if (!java.util.Objects.equals(item.getApplicantId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅买家可确认收货");
        }
        // 必须处于待确认状态
        if (item.getEscrowState() == null || item.getEscrowState() != 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前担保交易状态不允许确认收货");
        }
        // CAS原子更新: escrowState 0→1
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, id)
                        .eq(Secondhand::getEscrowState, 0)
                        .set(Secondhand::getEscrowState, 1)
                        .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "确认收货失败，请刷新后重试");
        }
        // P1-T1.6: 触发打款给卖家，失败落补偿表（不吞异常）
        if (item.getPublisherId() != null && item.getOrderCost() != null) {
            try {
                walletService.addBalanceInternal(item.getPublisherId(), item.getOrderCost(),
                        "二手交易担保打款(订单: " + id + ")", "SECONDHAND_ESCROW");
                log.info("二手交易担保打款成功: id={}, sellerId={}, amount={}", id, item.getPublisherId(), item.getOrderCost());
            } catch (Exception e) {
                log.error("二手交易担保打款失败，已落补偿表: id={}, sellerId={}, amount={}, err={}",
                        id, item.getPublisherId(), item.getOrderCost(), e.getMessage(), e);
                paymentCompensationService.recordCompensation(
                        id, item.getPublisherId(), item.getOrderCost(),
                        "ESCROW_RELEASE", id, e.getMessage());
            }
        }
        log.info("买家确认收货: id={}, buyerId={}", id, userId);
    }

    /**
     * BUG-P1-13: 超时自动确认收货
     * 定时任务每30分钟执行，将7天前已售但未确认收货的订单自动确认
     */
    @Override
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 1800000) // 30分钟
    @Transactional(rollbackFor = Exception.class)
    public int autoConfirmEscrow() {
        LocalDateTime expireTime = LocalDateTime.now().minusDays(7);
        // 查询超时未确认的担保交易
        List<Secondhand> expiredItems = list(
                new LambdaQueryWrapper<Secondhand>()
                        .eq(Secondhand::getEscrowState, 0)
                        .eq(Secondhand::getOrderState, 2) // 已售
                        .lt(Secondhand::getFinishTime, expireTime));
        if (expiredItems.isEmpty()) {
            return 0;
        }
        int confirmedCount = 0;
        for (Secondhand item : expiredItems) {
            // CAS原子更新: escrowState 0→1
            int affected = baseMapper.update(null,
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                            .eq(Secondhand::getId, item.getId())
                            .eq(Secondhand::getEscrowState, 0)
                            .set(Secondhand::getEscrowState, 1)
                            .set(Secondhand::getUpdateTime, LocalDateTime.now()));
            if (affected > 0) {
                confirmedCount++;
                // P1-T1.6: 触发打款给卖家，失败落补偿表（不吞异常）
                if (item.getPublisherId() != null && item.getOrderCost() != null) {
                    try {
                        walletService.addBalanceInternal(item.getPublisherId(), item.getOrderCost(),
                                "二手交易担保自动打款(订单: " + item.getId() + ")", "SECONDHAND_ESCROW_AUTO");
                        log.info("二手交易担保自动打款成功: id={}, sellerId={}, amount={}",
                                item.getId(), item.getPublisherId(), item.getOrderCost());
                    } catch (Exception e) {
                        log.error("二手交易担保自动打款失败，已落补偿表: id={}, sellerId={}, err={}",
                                item.getId(), item.getPublisherId(), e.getMessage(), e);
                        paymentCompensationService.recordCompensation(
                                item.getId(), item.getPublisherId(), item.getOrderCost(),
                                "ESCROW_RELEASE", item.getId(), e.getMessage());
                    }
                }
                log.info("二手交易超时自动确认: id={}, finishTime={}", item.getId(), item.getFinishTime());
            }
        }
        if (confirmedCount > 0) {
            log.info("二手交易超时自动确认任务完成: 确认 {} 笔交易", confirmedCount);
        }
        return confirmedCount;
    }
}
