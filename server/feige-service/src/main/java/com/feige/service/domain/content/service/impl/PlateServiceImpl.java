package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.entity.UserPlate;
import com.feige.service.domain.content.mapper.PlateMapper;
import com.feige.service.domain.content.mapper.UserPlateMapper;
import com.feige.service.domain.content.service.PlateService;
import com.feige.common.utils.IdUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 板块服务实现
 * <p>
 * 收尾修复(r02 BUG-16): 板块关注关系从 Redis-only 落库到 bbs_userplate
 * （V32 迁移建表, uk(user_id, plate_id)）。Redis Set 保留为缓存并继续承担
 * toggle 的原子判定，DB 为关注状态的最终事实来源（isJoin 以 DB 为准，
 * Redis 异常时降级回源缓存）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlateServiceImpl extends ServiceImpl<PlateMapper, Plate> implements PlateService {

    private final StringRedisTemplate redisTemplate;
    private final UserPlateMapper userPlateMapper;

    /**
     * DIMC-07修复: plateList Spring Cache 管理器（feige-web CacheConfig 提供，RedisCacheManager）。
     * 计数对账任务绕过了 @CacheEvict 注解链路，需在计数变更后手动清空 plateList 缓存。
     * 单测环境无 Spring 上下文时为 null（对账方法内判空跳过缓存清理）。
     */
    @Autowired(required = false)
    private CacheManager cacheManager;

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
        // P2: plateState 由调用方（Controller 审核流）决定——admin 创建 0 直接上线、
        // 普通用户创建 2 待审核；此处仅在非法负值时兜底为正常
        if (plate.getPlateState() < 0) {
            plate.setPlateState(0);
        }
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
        // DIMC-07修复: upNum 经周期对账任务回填后恢复真实点赞口径；
        // 追加 contentNum/createTime 降序作为确定性 tiebreaker，避免恒 0 值并列时退化为插入序
        wrapper.orderByDesc(Plate::getUpNum)
               .orderByDesc(Plate::getContentNum)
               .orderByDesc(Plate::getCreateTime);
        return list(wrapper);
    }

    @Override
    public List<Plate> getMyPlates(String userId) {
        if (!StringUtils.hasText(userId)) {
            return Collections.emptyList();
        }
        List<UserPlate> memberships = userPlateMapper.selectList(new LambdaQueryWrapper<UserPlate>()
                .eq(UserPlate::getUserId, userId)
                .orderByDesc(UserPlate::getCreateTime));
        if (memberships == null || memberships.isEmpty()) {
            return Collections.emptyList();
        }

        List<String> plateIds = memberships.stream()
                .map(UserPlate::getPlateId)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        if (plateIds.isEmpty()) {
            return Collections.emptyList();
        }

        List<Plate> activePlates = list(new LambdaQueryWrapper<Plate>()
                .in(Plate::getPlateId, plateIds)
                .eq(Plate::getPlateState, 0));
        if (activePlates == null || activePlates.isEmpty()) {
            return Collections.emptyList();
        }

        Map<String, Plate> byId = activePlates.stream()
                .filter(plate -> StringUtils.hasText(plate.getPlateId()))
                .collect(Collectors.toMap(Plate::getPlateId, plate -> plate,
                        (first, ignored) -> first, LinkedHashMap::new));
        return plateIds.stream()
                .map(byId::get)
                .filter(java.util.Objects::nonNull)
                .toList();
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
            // r02 BUG-16修复: 同步删除DB关注关系(bbs_userplate)，失败回滚Redis保持一致
            try {
                userPlateMapper.delete(new LambdaQueryWrapper<UserPlate>()
                        .eq(UserPlate::getUserId, userId)
                        .eq(UserPlate::getPlateId, plateId));
            } catch (Exception e) {
                log.error("板块关注关系删除失败(已回滚Redis): plateId={}, userId={}, error={}",
                        plateId, userId, e.getMessage(), e);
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
            // r02 BUG-16修复: 关注关系落库 bbs_userplate（uk(user_id, plate_id)幂等）
            Plate plate = getById(plateId);
            try {
                userPlateMapper.insert(new UserPlate()
                        .setUserId(userId)
                        .setPlateId(plateId)
                        .setSchoolId(plate != null ? plate.getSchoolId() : null));
            } catch (DuplicateKeyException e) {
                // DB已存在关注关系（如Redis缓存丢失后重新SADD成功）— 幂等视为已加入，
                // 不再累加userNum，防止计数虚高
                log.warn("板块关注关系已存在(DB幂等拦截): plateId={}, userId={}", plateId, userId);
                return true;
            } catch (Exception e) {
                log.error("板块关注关系写入失败(已回滚Redis): plateId={}, userId={}, error={}",
                        plateId, userId, e.getMessage(), e);
                redisTemplate.opsForSet().remove(joinKey, userId);
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "加入板块失败");
            }
            boolean dbUpdated = update(new LambdaUpdateWrapper<Plate>()
                    .eq(Plate::getPlateId, plateId)
                    .setSql("userNum = userNum + 1"));
            if (!dbUpdated) {
                // DB更新失败，回滚Redis操作与关注关系行
                redisTemplate.opsForSet().remove(joinKey, userId);
                deleteUserPlateQuietly(plateId, userId);
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "加入板块失败");
            }
            // Bug#69修复: 为Redis Set设置TTL(30天) — 现降级为缓存语义，DB为最终事实
            redisTemplate.expire(joinKey, 30, java.util.concurrent.TimeUnit.DAYS);
            // Bug #149修复: 清除板块缓存
            clearPlateCache(plateId);
            return true;
        }
    }

    /** 尽力删除关注关系行（userNum 更新失败回滚用），失败仅记日志（外层异常触发事务回滚兜底） */
    private void deleteUserPlateQuietly(String plateId, String userId) {
        try {
            userPlateMapper.delete(new LambdaQueryWrapper<UserPlate>()
                    .eq(UserPlate::getUserId, userId)
                    .eq(UserPlate::getPlateId, plateId));
        } catch (Exception e) {
            log.warn("回滚板块关注关系行失败: plateId={}, userId={}, error={}", plateId, userId, e.getMessage());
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
        if (!StringUtils.hasText(plateId) || !StringUtils.hasText(userId)) {
            return false;
        }
        // r02 BUG-16修复: 关注关系以 DB(bbs_userplate) 为准，Redis Set 降级为缓存
        try {
            Long count = userPlateMapper.selectCount(new LambdaQueryWrapper<UserPlate>()
                    .eq(UserPlate::getUserId, userId)
                    .eq(UserPlate::getPlateId, plateId));
            boolean joined = count != null && count > 0;
            if (joined) {
                // 缓存回填 + 滑动续期(30天)，保持原缓存语义
                String joinKey = "feige:plate:join:" + plateId;
                try {
                    redisTemplate.opsForSet().add(joinKey, userId);
                    redisTemplate.expire(joinKey, 30, java.util.concurrent.TimeUnit.DAYS);
                } catch (Exception cacheEx) {
                    log.debug("板块关注缓存回填失败(不影响结果): plateId={}, error={}", plateId, cacheEx.getMessage());
                }
            }
            return joined;
        } catch (Exception e) {
            // DB 异常时降级回 Redis 缓存判定（原行为），仍失败则视为未关注，不抛 500
            log.warn("板块关注状态DB查询失败，降级回Redis: plateId={}, userId={}, error={}",
                    plateId, userId, e.getMessage());
            try {
                String joinKey = "feige:plate:join:" + plateId;
                return Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(joinKey, userId));
            } catch (Exception cacheEx) {
                log.warn("板块关注状态缓存降级查询也失败: plateId={}, userId={}, error={}",
                        plateId, userId, cacheEx.getMessage());
                return false;
            }
        }
    }

    @Override
    public Set<String> getJoinedPlateIds(String userId, java.util.Collection<String> plateIds) {
        if (!StringUtils.hasText(userId) || plateIds == null || plateIds.isEmpty()) {
            return Collections.emptySet();
        }
        try {
            List<UserPlate> rows = userPlateMapper.selectList(new LambdaQueryWrapper<UserPlate>()
                    .eq(UserPlate::getUserId, userId)
                    .in(UserPlate::getPlateId, plateIds));
            return rows.stream().map(UserPlate::getPlateId).collect(Collectors.toSet());
        } catch (Exception e) {
            log.warn("批量查询用户关注板块失败(降级为全部未关注): userId={}, error={}", userId, e.getMessage());
            return Collections.emptySet();
        }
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

    // ==================== DIMC-07: 板块计数对账 ====================

    /**
     * DIMC-07修复(dim-consistency A-7): bbs_plate.upNum/downNum/contentNum 三列自创建后
     * 全仓无更新点恒为 0（"死计数"），板块热门排序 orderByDesc(upNum) 退化为插入序；
     * userNum 虽有 toggleJoin 增量维护，但缓存丢失等场景仍可能与事实源漂移。
     * <p>
     * 本方法按事实源一次性对账回填（审计建议方案：周期任务按 bbs_content 聚合回填）：
     * <ul>
     *   <li>contentNum = bbs_content 中该板块未下架(contentState<>3)且未删除(deleted=0)的帖子数</li>
     *   <li>upNum / downNum = 该板块全部有效帖子的点赞/点踩合计（帖子点赞为既有的 CAS+GREATEST
     *       增量维护口径，此处聚合即事实源）</li>
     *   <li>userNum = bbs_userplate 中该板块关注关系行数（DB 为关注事实源，r02 BUG-16 口径）</li>
     * </ul>
     * 单条原子 UPDATE + 关联子查询，天然幂等；bbs_plate 为小表，逐行相关子查询成本可控。
     * 帖子发布/删除路径位于 content 域（发帖 +1/删帖 -1 的实时增量接线由该域负责），
     * 本对账任务保证任意漂移（含历史存量）最终收敛。
     *
     * @return 实际发生变化的板块行数（MySQL 无变化行不计入 affected rows）
     */
    @Override
    public int reconcileCountersFromFactSource() {
        int changed = baseMapper.update(null,
                new LambdaUpdateWrapper<Plate>()
                        .setSql("contentNum = (SELECT COUNT(*) FROM bbs_content c " +
                                "WHERE c.plateId = bbs_plate.plateId AND c.contentState <> 3 AND c.deleted = 0)")
                        .setSql("upNum = (SELECT COALESCE(SUM(c.upNum), 0) FROM bbs_content c " +
                                "WHERE c.plateId = bbs_plate.plateId AND c.contentState <> 3 AND c.deleted = 0)")
                        .setSql("downNum = (SELECT COALESCE(SUM(c.downNum), 0) FROM bbs_content c " +
                                "WHERE c.plateId = bbs_plate.plateId AND c.contentState <> 3 AND c.deleted = 0)")
                        .setSql("userNum = (SELECT COUNT(*) FROM bbs_userplate up " +
                                "WHERE up.plate_id = bbs_plate.plateId)"));
        if (changed > 0) {
            // 计数变更后清空 plateList 列表缓存（对账绕过 @CacheEvict 注解链路，手动清理）
            evictPlateListCache();
        }
        return changed;
    }

    /**
     * DIMC-07修复: 板块计数周期对账任务（每 30 分钟，ShedLock 多实例互斥）。
     * 幂等可重入；失败仅记日志，不影响下次调度。
     */
    @Scheduled(fixedDelay = 1_800_000, initialDelay = 300_000)
    @SchedulerLock(name = "reconcilePlateCounters", lockAtMostFor = "PT30M", lockAtLeastFor = "PT2M")
    public void reconcilePlateCountersScheduled() {
        try {
            int changed = reconcileCountersFromFactSource();
            if (changed > 0) {
                log.info("板块计数对账任务: 共回填 {} 个板块的 contentNum/upNum/downNum/userNum", changed);
            }
        } catch (Exception e) {
            log.error("板块计数对账任务执行失败", e);
        }
    }

    /** 清空 plateList Spring Cache（RedisCacheManager），失败仅记日志不阻断对账 */
    private void evictPlateListCache() {
        try {
            if (cacheManager == null) {
                return;
            }
            Cache cache = cacheManager.getCache("plateList");
            if (cache != null) {
                cache.clear();
            }
        } catch (Exception e) {
            log.warn("清空plateList缓存失败(等待1小时TTL自然过期): {}", e.getMessage());
        }
    }
}
