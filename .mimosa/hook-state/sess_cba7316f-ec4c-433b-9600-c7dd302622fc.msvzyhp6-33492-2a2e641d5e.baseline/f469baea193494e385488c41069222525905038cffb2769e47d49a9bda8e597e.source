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

        plate.setPlateId(IdUtils.generateId());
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
    public boolean toggleJoin(String plateId, String userId) {
        String joinKey = "feige:plate:join:" + plateId;
        Boolean isMember = redisTemplate.opsForSet().isMember(joinKey, userId);

        if (Boolean.TRUE.equals(isMember)) {
            // Bug修复: DB更新在先，Redis操作在后，确保DB成功后才修改Redis
            // 修复并发Bug: 原子SQL减1，防止read-modify-write丢失更新
            boolean dbUpdated = update(new LambdaUpdateWrapper<Plate>()
                    .eq(Plate::getPlateId, plateId)
                    .setSql("userNum = GREATEST(0, userNum - 1)"));
            if (dbUpdated) {
                redisTemplate.opsForSet().remove(joinKey, userId);
            }
            return false;
        } else {
            // Bug修复: DB更新在先，Redis操作在后，确保DB成功后才修改Redis
            // 修复并发Bug: 原子SQL加1，防止read-modify-write丢失更新
            boolean dbUpdated = update(new LambdaUpdateWrapper<Plate>()
                    .eq(Plate::getPlateId, plateId)
                    .setSql("userNum = userNum + 1"));
            if (dbUpdated) {
                redisTemplate.opsForSet().add(joinKey, userId);
                // Bug#69修复: 为Redis Set设置TTL(30天)，防止废弃板块的Join记录永不过期导致内存泄漏
                redisTemplate.expire(joinKey, 30, java.util.concurrent.TimeUnit.DAYS);
            }
            return true;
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
