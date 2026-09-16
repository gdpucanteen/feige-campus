package com.feige.service.domain.rating.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.SecurityUtils;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.rating.entity.RatingCategory;
import com.feige.service.domain.rating.entity.RatingLike;
import com.feige.service.domain.rating.entity.RatingObject;
import com.feige.service.domain.social.entity.UserRating;
import com.feige.service.domain.rating.mapper.RatingCategoryMapper;
import com.feige.service.domain.rating.mapper.RatingLikeMapper;
import com.feige.service.domain.rating.mapper.RatingObjectMapper;
import com.feige.service.domain.social.service.UserRatingService;
import com.feige.service.domain.rating.service.RatingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 评分系统Service实现
 * 重构: 从 RatingController 迁入全部业务逻辑，Controller 仅做路由
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RatingServiceImpl extends ServiceImpl<RatingCategoryMapper, RatingCategory> implements RatingService {

    private final RatingObjectMapper ratingObjectMapper;
    private final UserRatingService userRatingService;
    private final RatingLikeMapper ratingLikeMapper;
    /** A-4修复(dim-consistency): 点赞/点踩并发防重守卫（第一道防线；V50 唯一索引为最终兜底） */
    private final StringRedisTemplate stringRedisTemplate;

    /**
     * A-4修复: 守卫键前缀与 TTL。键含 userId，一人一评价一条（赞/踩共用，同 selectOne 口径）；
     * TTL 30 天对齐项目防重键口径（comment:like / vote 防重同款）。提交后键保留仅覆盖并发窗口，
     * 长期防重以 bbs_ratinglike 行 + existing 查询 + V50 唯一索引为准。
     */
    private static final String RATING_LIKE_GUARD_PREFIX = "rating:like:";
    private static final Duration RATING_LIKE_GUARD_TTL = Duration.ofDays(30);

    // ========== 分类管理 ==========

    @Override
    public List<RatingCategory> getCategoryList(Integer schoolId) {
        return list(new LambdaQueryWrapper<RatingCategory>()
                .eq(RatingCategory::getSchoolId, schoolId)
                .eq(RatingCategory::getStatus, 1)
                .orderByAsc(RatingCategory::getSortOrder));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RatingCategory createCategory(RatingCategory category, String userId) {
        if (category.getSchoolId() == null || !StringUtils.hasText(category.getCategoryName())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "学校ID和分类名称不能为空");
        }
        category.setCreatorId(userId);
        category.setStatus(1);
        category.setCreateTime(LocalDateTime.now());
        category.setUpdateTime(LocalDateTime.now());
        save(category);
        return category;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteCategory(Long categoryId, String userId, boolean isAdmin) {
        RatingCategory cat = getById(categoryId);
        if (cat == null) throw new BusinessException(ErrorCode.NOT_FOUND, "分类不存在");
        // 修复: 仅创建者或管理员可删除
        if (!isAdmin && (cat.getCreatorId() == null || !cat.getCreatorId().equals(userId))) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权删除此分类");
        }
        // 修复: 使用原子UPDATE只更新目标字段
        update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<RatingCategory>()
                .eq(RatingCategory::getId, categoryId)
                .set(RatingCategory::getStatus, 0)
                .set(RatingCategory::getUpdateTime, LocalDateTime.now()));
    }

    // ========== 评分对象管理 ==========

    @Override
    public List<RatingObject> getObjectList(Integer schoolId, Long categoryId, String keyword) {
        LambdaQueryWrapper<RatingObject> wrapper = new LambdaQueryWrapper<RatingObject>()
                .eq(RatingObject::getSchoolId, schoolId)
                .eq(RatingObject::getStatus, 1);
        if (categoryId != null) wrapper.eq(RatingObject::getCategoryId, categoryId);
        if (StringUtils.hasText(keyword)) wrapper.like(RatingObject::getObjectName, keyword);
        wrapper.orderByDesc(RatingObject::getRatingCount);
        return ratingObjectMapper.selectList(wrapper);
    }

    /**
     * FIX-BUG-03修复: 分页查询评分对象列表
     */
    @Override
    public Page<RatingObject> getObjectListPage(Integer schoolId, Long categoryId, String keyword, int page, int pageSize) {
        // R07-BUG-8修复: 该公开/登录分页接口遗漏上限（同 getRatingListPage/searchByCourseOrTeacherPage 补齐），
        // page/pageSize 原样透传可被超大 pageSize 放大查询
        if (pageSize > 100) pageSize = 100;
        if (page < 1) page = 1;
        LambdaQueryWrapper<RatingObject> wrapper = new LambdaQueryWrapper<RatingObject>()
                .eq(RatingObject::getSchoolId, schoolId)
                .eq(RatingObject::getStatus, 1);
        if (categoryId != null) wrapper.eq(RatingObject::getCategoryId, categoryId);
        if (StringUtils.hasText(keyword)) wrapper.like(RatingObject::getObjectName, keyword);
        wrapper.orderByDesc(RatingObject::getRatingCount);
        return ratingObjectMapper.selectPage(new Page<>(page, pageSize), wrapper);
    }

    @Override
    // BUG-P2-18修复: 移除 @Transactional，浏览量自增改为独立SQL，避免长事务
    public RatingObject getObjectDetail(Long objectId) {
        RatingObject obj = ratingObjectMapper.selectById(objectId);
        enforceSchoolAccess(obj != null ? obj.getSchoolId() : null);
        if (obj == null) throw new BusinessException(ErrorCode.NOT_FOUND, "对象不存在");
        // 修复Bug#47: 使用原子SQL更新浏览量，防止并发Lost Update
        // BUG-P2-18修复: 浏览量自增直接执行SQL（auto-commit），不开启事务避免长事务
        // 原实现 getObjectDetail 带 @Transactional 导致 SELECT+UPDATE 在同一事务中，延长事务时间
        // 现改为: SELECT 不在事务中，UPDATE 单条SQL auto-commit
        ratingObjectMapper.update(null,
                new LambdaUpdateWrapper<RatingObject>()
                        .eq(RatingObject::getId, objectId)
                        .setSql("view_count = view_count + 1"));
        obj.setViewCount(obj.getViewCount() != null ? obj.getViewCount() + 1 : 1);
        return obj;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RatingObject createObject(RatingObject obj, String userId) {
        obj.setCreatorId(userId);
        obj.setStatus(1);
        obj.setAverageScore(0.0);
        obj.setRatingCount(0);
        obj.setViewCount(0);
        obj.setCreateTime(LocalDateTime.now());
        obj.setUpdateTime(LocalDateTime.now());
        ratingObjectMapper.insert(obj);
        return obj;
    }

    // ========== 用户评分 ==========

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserRating rate(UserRating rating, String userId) {
        if (rating.getObjectId() == null || rating.getScore() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "对象ID和分数不能为空");
        }
        if (rating.getScore() < 0 || rating.getScore() > 10) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "分数范围0-10");
        }

        // 幂等校验（通过 social 上下文服务调用，避免跨上下文访问 Mapper）
        // Resolve the rated object on the server. Trusting a client supplied
        // schoolId permits orphan ratings and cross-school writes.
        RatingObject object = ratingObjectMapper.selectById(rating.getObjectId());
        if (object == null || (object.getStatus() != null && object.getStatus() != 1)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "rating object is missing or inactive");
        }
        enforceSchoolAccess(object.getSchoolId());

        UserRating exist = userRatingService.getByObjectAndUser(rating.getObjectId(), userId);
        if (exist != null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已评分过，不能重复评分");
        }
        
        rating.setUserId(userId);
        rating.setSchoolId(object.getSchoolId());
        rating.setStatus(1);
        rating.setLikeCount(0);
        rating.setCreateTime(LocalDateTime.now());
        rating.setUpdateTime(LocalDateTime.now());
        try {
            userRatingService.save(rating);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 修复Bug#48: 并发评分时唯一约束兜底 — DIMC-06修复(V50)后
            // uk_user_rating_object_user(object_id,user_id) 已落地，本兜底真实生效
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已评分过，不能重复评分");
        }
        
        // SEC-M06修复: 使用子查询在 UPDATE 中直接计算聚合值，避免查询与更新之间的事务隔离级别不一致
        // Bug #225修复: 原代码使用字符串拼接SQL，存在注入风险，改为参数化查询
        ratingObjectMapper.update(null,
                new LambdaUpdateWrapper<RatingObject>()
                        .eq(RatingObject::getId, rating.getObjectId())
                        .setSql("average_score = (SELECT COALESCE(AVG(score), 0.0) FROM bbs_user_rating WHERE object_id = {0})", rating.getObjectId())
                        .setSql("rating_count = (SELECT COUNT(*) FROM bbs_user_rating WHERE object_id = {0})", rating.getObjectId())
                        .set(RatingObject::getUpdateTime, LocalDateTime.now()));

        log.info("用户评分: objectId={}, userId={}, score={}", rating.getObjectId(), userId, rating.getScore());
        return rating;
    }

    @Override
    public List<UserRating> getRatingList(Long objectId) {
        // Bug #227修复: 原实现返回全部评分无分页，改为分页查询
        return getRatingListPage(objectId, 1, 50).getRecords();
    }

    /**
     * V3-R2-3: 查询用户对某对象的已有评分（未评过返回 null）
     */
    @Override
    public UserRating getMyRating(Long objectId, String userId) {
        if (objectId == null || userId == null) {
            return null;
        }
        return userRatingService.getByObjectAndUser(objectId, userId);
    }

    /**
     * Bug #227: 分页查询评分列表
     */
    @Override
    public Page<UserRating> getRatingListPage(Long objectId, int pageNum, int pageSize) {
        if (pageSize > 100) pageSize = 100;
        return userRatingService.pageByObject(objectId, pageNum, pageSize);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void likeRating(Long ratingId, String userId) {
        UserRating rating = userRatingService.getById(ratingId);
        enforceSchoolAccess(rating != null ? rating.getSchoolId() : null);
        if (rating == null) throw new BusinessException(ErrorCode.NOT_FOUND, "评分不存在");

        // Bug修复: 检查是否已存在任何记录(赞或踩)
        RatingLike existing = ratingLikeMapper.selectOne(
                new LambdaQueryWrapper<RatingLike>()
                        .eq(RatingLike::getRatingId, ratingId)
                        .eq(RatingLike::getUserId, userId));
        if (existing != null) {
            if (existing.getIsDislike() != null && existing.getIsDislike() == 1) {
// 已点踩→切换为点赞
// SVC-RATING-01修复: 使用 CAS 更新，确保只有真正从 isDislike=1 切换到 0 时才递增点赞数
int updated = ratingLikeMapper.update(null,
    new LambdaUpdateWrapper<RatingLike>()
        .eq(RatingLike::getId, existing.getId())
        .eq(RatingLike::getIsDislike, 1) // CAS: 只有当前是点踩状态才更新
        .set(RatingLike::getIsDislike, 0)
        .set(RatingLike::getUpdateTime, LocalDateTime.now()));
if (updated > 0) {
    // CAS 成功，说明本次操作真正切换了状态，才递增点赞数
    userRatingService.incrementLikeCount(ratingId);
}
            } else {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已点赞过");
            }
            return;
        }

        // A-4修复(dim-consistency): 并发守卫（第一道防线）。V50 已落地
        // uk_ratinglike_rating_user(rating_id,user_id) 唯一索引，双行插入已被 DB 根除；
        // SETNX 守卫继续保留用于拦截明显重复请求（省一次必然失败的写入与异常开销）。
        // SETNX 失败说明同用户同评价的写请求已在途（DB 行即将落库），当前请求判定为
        // 并发重复点赞直接拒绝；Redis 异常时守卫降级放行，由下方唯一索引兜底。
        if (!tryAcquireRatingLikeGuard(ratingId, userId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已点赞过");
        }

        // 记录点赞关系 — DIMC-06修复(V50): uk_ratinglike_rating_user 唯一索引已落地，
        // 本 catch 由"死代码兜底"转为真实兜底: 并发窗口下另一请求已插入同 (ratingId,userId)
        // 行并负责 like_count+1，此处按幂等成功处理（不重复自增），
        // 与 existing 查询命中后的"已点赞"终态一致。
        RatingLike like = new RatingLike();
        like.setId(IdUtils.generateOrderedId());
        like.setRatingId(ratingId);
        like.setUserId(userId);
        like.setIsDislike(0);
        like.setCreateTime(LocalDateTime.now());
        like.setUpdateTime(LocalDateTime.now());
        try {
            ratingLikeMapper.insert(like);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            log.info("点赞幂等命中唯一约束(并发已插入): ratingId={}, userId={}", ratingId, userId);
            return;
        }

        // 原子自增点赞数
        userRatingService.incrementLikeCount(ratingId);
    }

    /**
     * 课程评价专属特性: 点踩(取消点赞)
     * 修复: 旧系统支持 up_num/down_num，新系统仅有点赞。增加点踩功能。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void dislikeRating(Long ratingId, String userId) {
        UserRating rating = userRatingService.getById(ratingId);
        enforceSchoolAccess(rating != null ? rating.getSchoolId() : null);
        if (rating == null) throw new BusinessException(ErrorCode.NOT_FOUND, "评分不存在");

        // Bug修复: 检查是否已存在任何记录(赞或踩)
        RatingLike existing = ratingLikeMapper.selectOne(
                new LambdaQueryWrapper<RatingLike>()
                        .eq(RatingLike::getRatingId, ratingId)
                        .eq(RatingLike::getUserId, userId));
        if (existing != null) {
            if (existing.getIsDislike() != null && existing.getIsDislike() == 1) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已点踩过");
            } else {
                // Bug #226修复: 使用 CAS 原子更新，确保只有从 isDislike=0 切换到 1 时才递减点赞数
                int updated = ratingLikeMapper.update(null,
                        new LambdaUpdateWrapper<RatingLike>()
                                .eq(RatingLike::getId, existing.getId())
                                .eq(RatingLike::getIsDislike, 0) // CAS: 只有当前是点赞状态才更新
                                .set(RatingLike::getIsDislike, 1)
                                .set(RatingLike::getUpdateTime, LocalDateTime.now()));
                if (updated > 0) {
                    // CAS 成功，说明本次操作真正切换了状态，递减点赞数
                    userRatingService.decrementLikeCount(ratingId);
                }
            }
            return;
        }

        // A-4修复(dim-consistency): 并发守卫（第一道防线，V50 唯一索引已落地后保留，同 likeRating）
        //（一人一评价仅允许一条记录，赞/踩互斥与 selectOne 口径一致）
        if (!tryAcquireRatingLikeGuard(ratingId, userId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已点踩过");
        }

        // 记录点踩关系 — DIMC-06修复(V50): 唯一索引落地后的真实兜底，
        // 并发已插入同键行时幂等成功返回（点踩本身不修改 like_count）
        RatingLike dislike = new RatingLike();
        dislike.setId(IdUtils.generateOrderedId());
        dislike.setRatingId(ratingId);
        dislike.setUserId(userId);
        dislike.setIsDislike(1);
        dislike.setCreateTime(LocalDateTime.now());
        dislike.setUpdateTime(LocalDateTime.now());
        try {
            ratingLikeMapper.insert(dislike);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            log.info("点踩幂等命中唯一约束(并发已插入): ratingId={}, userId={}", ratingId, userId);
            return;
        }

        // 点踩不修改like_count（语义更准确）
        log.info("用户点踩: ratingId={}, userId={}", ratingId, userId);
    }

    /**
     * 课程评价专属特性: 按课程名/老师名搜索评分对象
     */
    @Override
    public List<RatingObject> searchByCourseOrTeacher(String keyword, Integer schoolId) {
        // Bug #227修复: 委托给分页方法，默认取前100条
        return searchByCourseOrTeacherPage(keyword, schoolId, 1, 100).getRecords();
    }

    /**
     * Bug #227修复: 按课程名/老师名搜索评分对象，增加分页
     */
    @Override
    public Page<RatingObject> searchByCourseOrTeacherPage(String keyword, Integer schoolId, int pageNum, int pageSize) {
        if (pageSize > 100) pageSize = 100;
        LambdaQueryWrapper<RatingObject> wrapper = new LambdaQueryWrapper<RatingObject>()
                .eq(RatingObject::getSchoolId, schoolId)
                .eq(RatingObject::getStatus, 1);
        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like(RatingObject::getObjectName, keyword)
                    .or().like(RatingObject::getDescription, keyword));
        }
        wrapper.orderByDesc(RatingObject::getRatingCount);
        return ratingObjectMapper.selectPage(new Page<>(pageNum, pageSize), wrapper);
    }

    /**
     * A-4修复(dim-consistency): 评分点赞/点踩并发守卫（第一道防线）。
     * V50 已落地 uk_ratinglike_rating_user(rating_id,user_id) 唯一索引（DB 级最终兜底），
     * 守卫在其之前拦截明显重复请求，避免必然失败的写入与异常开销：
     * 以 Redis SETNX（key=rating:like:{ratingId}:{userId}，TTL 30 天对齐项目防重键口径）互斥：
     * 守卫失败判定为并发重复直接拒绝；守卫成功但事务回滚时在 afterCompletion 释放键允许重试，
     * 提交后保留键（DB 行已落库，existing 查询接管长期防重）。Redis 异常时降级放行保持原行为
     * （可用性优先，与 acquireCreateLock 同款权衡），此时由 V50 唯一索引 +
     * DuplicateKeyException 幂等兜底保证不双计。
     *
     * @return true=获守卫成功（或 Redis 不可用降级放行）；false=并发重复，调用方直接拒绝
     */
    private boolean tryAcquireRatingLikeGuard(Long ratingId, String userId) {
        String guardKey = RATING_LIKE_GUARD_PREFIX + ratingId + ":" + userId;
        try {
            Boolean absent = stringRedisTemplate.opsForValue().setIfAbsent(guardKey, "1", RATING_LIKE_GUARD_TTL);
            if (Boolean.FALSE.equals(absent)) {
                // 他请求持守卫在途：判定并发重复。不触碰他人守卫键（误删会给第三个请求开重复窗口）
                return false;
            }
            registerGuardReleaseOnRollback(guardKey);
            return true;
        } catch (Exception redisEx) {
            log.warn("评分点赞并发守卫获取异常(Redis不可用?), 降级放行保持原行为: key={}, err={}",
                    guardKey, redisEx.getMessage());
            return true;
        }
    }

    /**
     * 守卫获取成功后注册事务回滚释放：仅 STATUS_ROLLED_BACK 时删键（提交后键保留，
     * DB 行接管防重；误删会在 commit 与删键间隙给并发请求留重复窗口）。
     * 无事务上下文（单测等）不注册，30 天 TTL 兜底。
     */
    private void registerGuardReleaseOnRollback(String guardKey) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    try {
                        stringRedisTemplate.delete(guardKey);
                    } catch (Exception e) {
                        log.warn("评分点赞守卫回滚释放失败(30天TTL兜底): key={}", guardKey);
                    }
                }
            }
        });
    }

    private void enforceSchoolAccess(Integer objectSchoolId) {
        Long currentSchoolId = SecurityUtils.getCurrentSchoolId();
        if (currentSchoolId != null && objectSchoolId != null
                && !currentSchoolId.equals(objectSchoolId.longValue())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "cross-school rating access is forbidden");
        }
    }
}
