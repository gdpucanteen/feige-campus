package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.constant.CommonConstants;
import com.feige.common.enums.ContentState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.ContentMapper;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.ContentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 帖子服务实现 — 对齐原始 ContentService 的核心逻辑
 * 迁移变更：
 * 1. Date → LocalDateTime
 * 2. FastJSON → Jackson (不在此层直接使用)
 * 3. 字段名对齐原始 bbs_content 表 (contentState/contentText/contentUrl等)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ContentServiceImpl extends ServiceImpl<ContentMapper, Content> implements ContentService {

    private final StringRedisTemplate redisTemplate;
    private final BlockRecordService blockRecordService; // S3: 拉黑过滤

    /**
     * Lua脚本: 原子性检查+添加/移除点赞
     * 返回 1 表示新增点赞, 返回 0 表示取消点赞
     * 保证isMember和add/remove操作的原子性, 防止并发导致计数不一致
     */
    private static final DefaultRedisScript<Long> TOGGLE_LIKE_SCRIPT;

    /**
     * Lua脚本: 原子性收藏切换
     * 返回 1 表示新增收藏, 返回 0 表示取消收藏
     * 修复Bug#14: 防止SADD+SREM之间的竞态条件
     */
    private static final DefaultRedisScript<Long> COLLECT_TOGGLE_SCRIPT;
    static {
        TOGGLE_LIKE_SCRIPT = new DefaultRedisScript<>();
        TOGGLE_LIKE_SCRIPT.setScriptText(
            "if redis.call('SISMEMBER', KEYS[1], ARGV[1]) == 1 then " +
            "  redis.call('SREM', KEYS[1], ARGV[1]) " +
            "  return 0 " +
            "else " +
            "  redis.call('SADD', KEYS[1], ARGV[1]) " +
            "  return 1 " +
            "end"
        );
        TOGGLE_LIKE_SCRIPT.setResultType(Long.class);

        COLLECT_TOGGLE_SCRIPT = new DefaultRedisScript<>();
        COLLECT_TOGGLE_SCRIPT.setScriptText(
            "if redis.call('SISMEMBER', KEYS[1], ARGV[1]) == 1 then " +
            "  redis.call('SREM', KEYS[1], ARGV[1]) " +
            "  return 0 " +
            "else " +
            "  redis.call('SADD', KEYS[1], ARGV[1]) " +
            "  return 1 " +
            "end"
        );
        COLLECT_TOGGLE_SCRIPT.setResultType(Long.class);
    }

    // ============ 新接口实现 ============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Content publishContent(Content content) {
        // 1. 频率限制: 5分钟内最多3条
        // 修复Bug#12: Redis返回null时(连接异常)应拒绝请求而非绕过限流
        String rateKey = CommonConstants.RATE_LIMIT_KEY + "post:" + content.getUserId();
        Long count = redisTemplate.opsForValue().increment(rateKey);
        if (count == null) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "限流服务暂时不可用，请稍后重试");
        }
        if (count == 1) {
            redisTemplate.expire(rateKey, Duration.ofSeconds(CommonConstants.POST_RATE_WINDOW));
        }
        if (count > CommonConstants.POST_RATE_LIMIT) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "发帖过于频繁，请5分钟后再试");
        }

        // 2. 内容校验
        if (!StringUtils.hasText(content.getTitle()) || content.getTitle().length() > CommonConstants.MAX_TITLE_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "标题长度不合法");
        }
        if (!StringUtils.hasText(content.getContentText()) || content.getContentText().length() > CommonConstants.MAX_CONTENT_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "内容长度不合法");
        }

        // 3. XSS过滤
        content.setTitle(cleanXss(content.getTitle()));
        content.setContentText(cleanXss(content.getContentText()));

        // 4. 构建实体
        content.setContentId(IdUtils.generateId());
        content.setContentState(ContentState.NORMAL.getCode());
        content.setUpNum(0);
        content.setDownNum(0);
        content.setCommentNum(0);
        content.setForwardNum(0);
        content.setRealReadNum(0);
        content.setReadNum(0);
        content.setInformNum(0);
        content.setCreateTime(LocalDateTime.now());
        content.setUpdateTime(LocalDateTime.now());

        save(content);
        log.info("帖子发布成功: contentId={}, userId={}", content.getContentId(), content.getUserId());
        return content;
    }

    @Override
    public Page<Content> getHomeContents(int page, int pageSize, int schoolId,
                                          String plateId, String requestType,
                                          int contentType, String userId) {
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Content::getContentState, ContentState.NORMAL.getCode())
               .eq(Content::getSchoolId, schoolId);

        // 修复 S3: 过滤被当前用户拉黑的作者的内容
        if (StringUtils.hasText(userId)) {
            List<String> blockedUserIds = blockRecordService.list(
                    new LambdaQueryWrapper<com.feige.service.domain.content.entity.BlockRecord>()
                            .eq(com.feige.service.domain.content.entity.BlockRecord::getUserId, userId)
                            .select(com.feige.service.domain.content.entity.BlockRecord::getTargetId))
                    .stream()
                    .map(com.feige.service.domain.content.entity.BlockRecord::getTargetId)
                    .filter(StringUtils::hasText)
                    .toList();
            if (!blockedUserIds.isEmpty()) {
                wrapper.notIn(Content::getUserId, blockedUserIds);
            }
        }

        if (StringUtils.hasText(plateId)) {
            wrapper.eq(Content::getPlateId, plateId);
        }
        if (contentType >= 0) {
            wrapper.eq(Content::getContentType, contentType);
        }

        // 排序策略
        if ("hot".equals(requestType)) {
            wrapper.orderByDesc(Content::getUpNum);
        } else if ("essence".equals(requestType)) {
            wrapper.orderByDesc(Content::getRealReadNum);
        } else {
            wrapper.orderByDesc(Content::getCreateTime); // 默认最新
        }

        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    public Content getContentById(String contentId) {
        // 安全修复(13.5.2): 过滤已下架帖子，仅返回正常状态的帖子
        Content content = getOne(new LambdaQueryWrapper<Content>()
                .eq(Content::getContentId, contentId)
                .eq(Content::getContentState, ContentState.NORMAL.getCode()));
        if (content == null) {
            throw new BusinessException(ErrorCode.CONTENT_NOT_FOUND);
        }
        // 增加阅读量 (Redis缓存，定时同步)
        // 修复Bug#25: 同时更新DB的readNum字段，避免阅读量仅存Redis丢失
        String viewKey = "feige:content:views:" + contentId;
        Long viewCount = redisTemplate.opsForValue().increment(viewKey);
        if (viewCount != null && viewCount == 1) {
            redisTemplate.expire(viewKey, Duration.ofDays(7));
        }
        // 每10次阅读同步一次到DB，减少DB压力
        // Bug修复: 使用COALESCE防止NULL+10=NULL（旧记录read_num可能为NULL）
        if (viewCount != null && viewCount % 10 == 0) {
            lambdaUpdate().eq(Content::getContentId, contentId)
                    .setSql("read_num = COALESCE(read_num, 0) + 10")
                    .update();
        }
        return content;
    }

    @Override
    public Page<Content> getHistoryContents(int page, int pageSize, int schoolId,
                                             String requestType, int contentType,
                                             int duration, String userId) {
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Content::getContentState, ContentState.NORMAL.getCode());

        if (schoolId > 0) {
            wrapper.eq(Content::getSchoolId, schoolId);
        }
        if (contentType >= 0) {
            wrapper.eq(Content::getContentType, contentType);
        }
        if (duration > 0) {
            wrapper.ge(Content::getCreateTime, LocalDateTime.now().minusDays(duration));
        }

        // 热帖按点赞数排序
        wrapper.orderByDesc(Content::getUpNum);

        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    public Page<Content> searchContents(int page, int pageSize, int schoolId,
                                        String keyword, int contentType, String userId) {
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Content::getContentState, ContentState.NORMAL.getCode())
               .eq(Content::getSchoolId, schoolId);

        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like(Content::getTitle, keyword)
                    .or().like(Content::getContentText, keyword));
        }
        if (contentType >= 0) {
            wrapper.eq(Content::getContentType, contentType);
        }

        wrapper.orderByDesc(Content::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    public Page<Content> getUserContents(int page, int pageSize, String userId, int schoolId) {
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Content::getUserId, userId)
               .ne(Content::getContentState, ContentState.TAKEN_DOWN.getCode());

        if (schoolId > 0) {
            wrapper.eq(Content::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(Content::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteContent(String contentId, String userId) {
        Content content = getById(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.CONTENT_NOT_FOUND);
        }
        if (!java.util.Objects.equals(content.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.CONTENT_NO_PERMISSION, "无权删除他人帖子");
        }
        content.setContentState(ContentState.TAKEN_DOWN.getCode());
        content.setUpdateTime(LocalDateTime.now());
        updateById(content);
        log.info("帖子删除成功: contentId={}, userId={}", contentId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateContentState(String contentId, int state) {
        Content content = getById(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.CONTENT_NOT_FOUND);
        }
        // 修复: 使用原子UPDATE只更新目标字段
        update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Content>()
                .eq(Content::getContentId, contentId)
                .set(Content::getContentState, state)
                .set(Content::getUpdateTime, LocalDateTime.now()));
        log.info("帖子状态更新: contentId={}, state={}", contentId, state);
    }

    @Override
    public void likeContent(String contentId, String userId) {
        // 频率限制
        // 修复Bug#13: Redis返回null时(连接异常)应拒绝请求而非绕过限流
        String rateKey = CommonConstants.RATE_LIMIT_KEY + "like:" + userId;
        Long count = redisTemplate.opsForValue().increment(rateKey);
        if (count == null) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "限流服务暂时不可用，请稍后重试");
        }
        if (count == 1) {
            redisTemplate.expire(rateKey, Duration.ofSeconds(60));
        }
        if (count > CommonConstants.LIKE_RATE_LIMIT) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "点赞过于频繁");
        }

        // 安全修复: 使用Lua脚本保证原子性 — isMember+add/remove 不可分割
        String likeKey = "feige:like:content:" + contentId;
        Long result = redisTemplate.execute(
                TOGGLE_LIKE_SCRIPT,
                List.of(likeKey),
                userId
        );

        if (result != null && result == 1) {
            // 新增点赞
            lambdaUpdate().eq(Content::getContentId, contentId)
                    .setSql("up_num = up_num + 1")
                    .update();
        } else {
            // 取消点赞 — 修复 Bug-H6: 使用 GREATEST 防止点赞数为负数
            lambdaUpdate().eq(Content::getContentId, contentId)
                    .setSql("up_num = GREATEST(0, up_num - 1)")
                    .update();
        }
    }

    // ============ 兼容旧接口 ============

    @Override
    public Page<Content> pageContents(int page, int size, Integer plateId, Integer schoolId,
                                       String keyword, String sort) {
        return getHomeContents(page, size, schoolId != null ? schoolId : 0,
                plateId != null ? String.valueOf(plateId) : "", sort, -1, null);
    }

    @Override
    public Content getContentDetail(String id) {
        return getContentById(id);
    }

    @Override
    public boolean toggleLike(String contentId, String userId) {
        // 修复: toggleLike 内部已通过Lua原子脚本处理 isMember+add/remove
        // 此方法直接委托给 likeContent，其返回值 result=1 表示新增点赞，result=0 表示取消
        likeContent(contentId, userId);
        // 重新查询当前状态（Lua脚本已保证原子性）
        return Boolean.TRUE.equals(redisTemplate.opsForSet().isMember("feige:like:content:" + contentId, userId));
    }

    @Override
    public boolean toggleCollect(String contentId, String userId) {
        // 修复Bug#14: 使用Lua脚本保证SADD+SREM的原子性，防止竞态条件
        String collectKey = "feige:collect:content:" + contentId;
        Long result = redisTemplate.execute(
                COLLECT_TOGGLE_SCRIPT,
                List.of(collectKey),
                userId
        );
        return result != null && result == 1;
    }

    @Override
    public boolean isCollected(String contentId, String userId) {
        // B2修复: 检查收藏状态，使用与 toggleCollect 相同的 Redis key
        String collectKey = "feige:collect:content:" + contentId;
        return Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(collectKey, userId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void foldContent(String contentId, String operatorId, String reason) {
        Content content = getById(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.CONTENT_NOT_FOUND);
        }
        // 修复: 使用原子UPDATE只更新目标字段
        update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Content>()
                .eq(Content::getContentId, contentId)
                .set(Content::getContentState, ContentState.FOLDED.getCode())
                .set(Content::getUpdateTime, LocalDateTime.now()));
        log.info("帖子折叠: contentId={}, operator={}, reason={}", contentId, operatorId, reason);
    }

    // ============ 工具方法 ============

    private String cleanXss(String html) {
        if (!StringUtils.hasText(html)) return html;
        return org.jsoup.Jsoup.clean(html, org.jsoup.safety.Safelist.relaxed());
    }
}
