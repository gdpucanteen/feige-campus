package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.mapper.PlateMapper;
import com.feige.service.domain.content.service.PlateService;
import com.feige.common.utils.IdUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 板块服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlateServiceImpl extends ServiceImpl<PlateMapper, Plate> implements PlateService {

    private final StringRedisTemplate redisTemplate;

    @Override
    @CacheEvict(value = "plateList", allEntries = true)
    public Plate createPlate(Plate plate) {
        if (!StringUtils.hasText(plate.getName())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "板块名称不能为空");
        }
        // Bug#71修复: schoolId可能为null，先做null检查防止拆箱NPE
        if (plate.getSchoolId() == null || plate.getSchoolId() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "学校ID不能为空");
        }

        plate.setPlateId(IdUtils.generateOrderedId());
        plate.setPlateState(0);
        plate.setContentNum(0);
        plate.setUserNum(0);
        plate.setUpNum(0);
        plate.setDownNum(0);
        plate.setCreateTime(LocalDateTime.now());
        plate.setUpdateTime(LocalDateTime.now());

        save(plate);
        log.info("板块创建成功: plateId={}, name={}, schoolId={}",
                plate.getPlateId(), plate.getName(), plate.getSchoolId());
        return plate;
    }

    @Override
    @Cacheable(value = "plateList", key = "#schoolId + ':' + #cateId")
    public List<Plate> getPlateList(int schoolId, int cateId) {
        LambdaQueryWrapper<Plate> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Plate::getSchoolId, schoolId)
               .eq(Plate::getPlateState, 0);
        if (cateId > 0) {
            wrapper.eq(Plate::getCateId, cateId);
        }
        // Bug#70修复: 排序方向应为降序(desc)，热门板块排在前面
        wrapper.orderByDesc(Plate::getUpNum);
        return list(wrapper);
    }

    @Override
    public Plate getPlateInfo(String plateId) {
        Plate plate = getById(plateId);
        if (plate == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "板块不存在");
        }
        return plate;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(value = "plateList", allEntries = true)
    public boolean toggleJoin(String plateId, String userId) {
        String joinKey = "feige:plate:join:" + plateId;

        // Bug #148修复: 使用Redis SET原子操作消除TOCTOU竞态
        // 原实现先isMember检查再操作，两步之间存在窗口期，并发请求可能同时判定"未加入"导致userNum重复+1
        // 改用SET的SREM原子操作：尝试移除，如果成功说明用户已加入(执行退出逻辑)，
        // 如果失败说明用户未加入(执行加入逻辑)
        Long removed = redisTemplate.opsForSet().remove(joinKey, userId);

        if (removed != null && removed > 0) {
            // 用户已加入 -> 退出
            boolean dbUpdated = update(new LambdaUpdateWrapper<Plate>()
                    .eq(Plate::getPlateId, plateId)
                    .setSql("userNum = GREATEST(0, userNum - 1)"));
            if (!dbUpdated) {
                // DB更新失败，回滚Redis操作：重新加入
                redisTemplate.opsForSet().add(joinKey, userId);
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "退出板块失败");
            }
            // Bug #149修复: 清除板块缓存，防止列表中userNum过期
            clearPlateCache(plateId);
            return false;
        } else {
            // 用户未加入 -> 加入
            // Bug #148修复: 使用SADD原子操作，如果已存在返回0，防止并发重复加入
            Long added = redisTemplate.opsForSet().add(joinKey, userId);
            if (added == null || added == 0) {
                // 并发情况下另一个请求已先加入，直接返回已加入
                return true;
            }
            boolean dbUpdated = update(new LambdaUpdateWrapper<Plate>()
                    .eq(Plate::getPlateId, plateId)
                    .setSql("userNum = userNum + 1"));
            if (!dbUpdated) {
                // DB更新失败，回滚Redis操作
                redisTemplate.opsForSet().remove(joinKey, userId);
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "加入板块失败");
            }
            // Bug#69修复: 为Redis Set设置TTL(30天)
            redisTemplate.expire(joinKey, 30, java.util.concurrent.TimeUnit.DAYS);
            // Bug #149修复: 清除板块缓存
            clearPlateCache(plateId);
            return true;
        }
    }

    /**
     * Bug #149: 清除板块相关缓存
     */
    private void clearPlateCache(String plateId) {
        try {
            redisTemplate.delete("plate:detail:" + plateId);
        } catch (Exception e) {
            log.warn("清除板块缓存失败: plateId={}, error={}", plateId, e.getMessage());
        }
    }

    @Override
    public boolean isJoin(String plateId, String userId) {
        String joinKey = "feige:plate:join:" + plateId;
        return Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(joinKey, userId));
    }

    @Override
    public Page<Plate> pagePlates(int pageNum, int pageSize, Integer schoolId, String keyword) {
        LambdaQueryWrapper<Plate> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(Plate::getSchoolId, schoolId);
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.like(Plate::getName, keyword);
        }
        wrapper.orderByDesc(Plate::getCreateTime);
        return page(new Page<>(pageNum, pageSize), wrapper);
    }
}
