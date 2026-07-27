package com.feige.service.domain.trade.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.enums.SecondhandStatus;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.trade.entity.Secondhand;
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

    @Override
    public Page<Secondhand> pageSecondhand(int page, int size, Integer schoolId,
                                            String keyword, String orderKind, String sort) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getOrderState, 0); // 待接单
        // Bug修复: 移除无意义的readNum查询条件（旧系统没有is_public字段，orderState=0即可筛选）

        if (schoolId != null) {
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
        String viewKey = "feige:secondhand:views:" + id;
        Long count = redisTemplate.opsForValue().increment(viewKey);
        redisTemplate.expire(viewKey, Duration.ofDays(7));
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
}
