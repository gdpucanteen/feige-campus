package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.constant.CommonConstants;
import com.feige.common.enums.ContentState;
import com.feige.common.event.ContentPublishedEvent;
import com.feige.common.event.DomainEventPublisher;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.entity.BlockRecord;
import com.feige.service.domain.content.entity.Admire;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.LikeRecord;
import com.feige.service.domain.content.mapper.ContentMapper;
import com.feige.service.domain.content.mapper.LikeRecordMapper;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 帖子服务实现 — 对齐原始 ContentService 的核心逻辑
 * 迁移变更：
 * 1. Date → LocalDateTime
 * 2. FastJSON → Jackson (不在此层直接使用)
 * 3. 字段名对齐原始 bbs_content 表 (contentState/contentText/contentUrl等)
 *
 * 工程师A 修复:
 * - BUG-P1-4: searchContents 启用 ES 搜索 + MySQL 降级
 * - BUG-P2-1: 点赞/收藏 Redis→DB 定时同步
 * - BUG-P2-3: 阅读量同步改进 + AOF 持久化建议
 * - BUG-P2-4: 拉黑列表 Redis 缓存（消除 N+1 查询）
 * - BUG-P2-13: 帖子详情返回点赞/收藏状态
 * - BUG-P2-21: 帖子发布时设置 mediaType 默认值
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ContentServiceImpl extends ServiceImpl<ContentMapper, Content> implements ContentService {

    // V2复审修复(V2-D2-02): 点赞/收藏 Set"合法清空"墓碑键 —
    // Set 最后一个成员取消后 Redis 自动删键，同步侧凭"键不存在"无法区分"全部取消"与"Redis 数据丢失"。
    // 取消至空集时写入带 TTL 的墓碑键（Lua 脚本原子完成），重新点赞时删除；同步侧据此区分两种场景。
    private static final String LIKE_SET_TOMBSTONE_PREFIX = "feige:like:empty:";
    private static final String COLLECT_SET_TOMBSTONE_PREFIX = "feige:collect:empty:";
    /** 墓碑 TTL: 覆盖多轮同步周期(5分钟/轮)；过期未同步完成则退化为"跳过DB删除+告警"保护 */
    private static final long LIKE_SET_TOMBSTONE_TTL_SECONDS = Duration.ofDays(7).toSeconds();

    private final StringRedisTemplate redisTemplate;
    private final BlockRecordService blockRecordService; // S3: 拉黑过滤
    private final DomainEventPublisher eventPublisher; // ARCH-009: 领域事件发布
    private final EsSearchService esSearchService; // BUG-P1-4: ES 搜索
    private final LikeRecordMapper likeRecordMapper; // BUG-P2-1: 点赞记录持久化
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper; // V2: 内容缓存序列化
    private final MessageProducer messageProducer; // P0-1: 互动通知接线
    private final ContentSecurityService contentSecurityService; // P0-2: 机审接入
    private final com.feige.service.domain.user.service.FocusService focusService; // P1-7: 关注流
    private final com.feige.service.domain.content.service.AdmireService admireService; // SVC-C02: 收藏/点赞列表关联查询
    private final com.feige.service.domain.content.service.TopicService topicService; // P0-10: 话题帖数回写
    private final com.feige.service.domain.user.service.UserService userService; // P1-9: 正文@提及解析
    private final com.feige.service.config.BusinessMetrics businessMetrics; // P3: 业务指标埋点

    // P1-5: 每日任务进度埋点 — 可缺省依赖（埋点为非关键路径，单元测试无需注入）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.social.service.TaskProgressService taskProgressService;

    // P2-8b: 信用分发帖策略 — 可缺省依赖（单元测试无需注入）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.user.service.UserCreditService userCreditService;

    /**
     * Lua脚本: 原子性检查+添加/移除点赞
     * 返回 1 表示新增点赞, 返回 0 表示取消点赞
     * 保证isMember和add/remove操作的原子性, 防止并发导致计数不一致
     * V2复审修复(V2-D2-02): KEYS[2]=清空墓碑键, ARGV[2]=墓碑TTL(秒) —
     * Set 移除最后一个成员后 Redis 会自动删键，同步侧无法区分"全部取消"与"Redis 数据丢失"。
     * 取消至空集时原子写入带 TTL 的墓碑键；重新点赞时删除墓碑。
     */
    private static final DefaultRedisScript<Long> TOGGLE_LIKE_SCRIPT;

    /**
     * Lua脚本: 原子性收藏切换
     * 返回 1 表示新增收藏, 返回 0 表示取消收藏
     * 修复Bug#14: 防止SADD+SREM之间的竞态条件
     * V2复审修复(V2-D2-02): 墓碑键语义同 TOGGLE_LIKE_SCRIPT
     */
    private static final DefaultRedisScript<Long> COLLECT_TOGGLE_SCRIPT;
    static {
        TOGGLE_LIKE_SCRIPT = new DefaultRedisScript<>();
        TOGGLE_LIKE_SCRIPT.setScriptText(
            "if redis.call('SISMEMBER', KEYS[1], ARGV[1]) == 1 then " +
            "  redis.call('SREM', KEYS[1], ARGV[1]) " +
            "  if redis.call('SCARD', KEYS[1]) == 0 then " +
            "    redis.call('SETEX', KEYS[2], ARGV[2], '1') " +
            "  end " +
            "  return 0 " +
            "else " +
            "  redis.call('SADD', KEYS[1], ARGV[1]) " +
            "  redis.call('DEL', KEYS[2]) " +
            "  return 1 " +
            "end"
        );
        TOGGLE_LIKE_SCRIPT.setResultType(Long.class);

        COLLECT_TOGGLE_SCRIPT = new DefaultRedisScript<>();
        COLLECT_TOGGLE_SCRIPT.setScriptText(
            "if redis.call('SISMEMBER', KEYS[1], ARGV[1]) == 1 then " +
            "  redis.call('SREM', KEYS[1], ARGV[1]) " +
            "  if redis.call('SCARD', KEYS[1]) == 0 then " +
            "    redis.call('SETEX', KEYS[2], ARGV[2], '1') " +
            "  end " +
            "  return 0 " +
            "else " +
            "  redis.call('SADD', KEYS[1], ARGV[1]) " +
            "  redis.call('DEL', KEYS[2]) " +
            "  return 1 " +
            "end"
        );
        COLLECT_TOGGLE_SCRIPT.setResultType(Long.class);
    }

    // ============ 新接口实现 ============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Content publishContent(Content content) {
        // P3: 业务指标 — 发帖耗时计时
        io.micrometer.core.instrument.Timer.Sample publishSample = businessMetrics.startPublishTimer();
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

        // P0-2: 机审接入发帖主流程 — 文本同步审核（Fail-Closed）
        // 审核不通过时拒绝发布，防止违规内容上线
        String textToCheck = content.getTitle() + "\n" + content.getContentText();
        if (!contentSecurityService.checkText(textToCheck, content.getUserId())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "内容包含违规信息，请修改后重新发布");
        }

        // 4. 构建实体
        content.setContentId(IdUtils.generateOrderedId());
        content.setContentState(ContentState.NORMAL.getCode());
        // P2-8b: 信用分发帖策略 — 受限用户先审后发，黑名单用户禁发
        if (userCreditService != null) {
            int policy = userCreditService.postPolicy(content.getUserId());
            if (policy == 2) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "信用分过低，暂时无法发帖，请联系管理员");
            }
            if (policy == 1) {
                content.setContentState(ContentState.PENDING_REVIEW.getCode());
                log.info("低信用用户发帖进入先审后发: userId={}, contentId={}", content.getUserId(), content.getContentId());
            }
        }
        content.setUpNum(0);
        content.setDownNum(0);
        content.setCommentNum(0);
        content.setForwardNum(0);
        content.setRealReadNum(0);
        content.setReadNum(0);
        content.setInformNum(0);
        // BUG-P2-21: 媒体类型默认值
        if (content.getMediaType() == null) {
            content.setMediaType(0);
        }
        content.setCreateTime(LocalDateTime.now());
        content.setUpdateTime(LocalDateTime.now());

        save(content);
        log.info("帖子发布成功: contentId={}, userId={}", content.getContentId(), content.getUserId());

        // P1-5: 每日任务埋点 — 发帖任务
        if (taskProgressService != null) {
            taskProgressService.track(content.getUserId(), com.feige.service.domain.social.service.TaskProgressService.TASK_POST);
        }

        // P1-9: 正文@提及解析 — 与评论区同规则，@昵称查用户并发送 MENTION 通知
        try {
            parseMentionsAndNotify(content.getContentText(), content.getUserId(), content.getContentId());
        } catch (Exception e) {
            log.warn("正文@提及解析失败: contentId={}, error={}", content.getContentId(), e.getMessage());
        }

        // P0-10: 话题帖数回写 — 每个话题标签 getOrCreate + postCount+1（失败不阻塞发帖）
        if (StringUtils.hasText(content.getTopicTags())) {
            for (String tag : content.getTopicTags().split(",")) {
                String topicName = tag.trim();
                if (!StringUtils.hasText(topicName)) continue;
                try {
                    topicService.incrementPostCount(topicName);
                } catch (Exception e) {
                    log.warn("话题帖数回写失败: topic={}, contentId={}, error={}",
                            topicName, content.getContentId(), e.getMessage());
                }
            }
        }

        // P0-2: 投递 AI 审核队列消息
        try {
            messageProducer.sendAiModerationMessage(
                    new com.feige.service.ai.ContentModerationTask(
                            content.getContentId(),
                            content.getUserId(),
                            content.getTitle() + "\n" + content.getContentText(),
                            "post"
                    )
            );
        } catch (Exception e) {
            log.warn("AI审核消息投递失败: contentId={}, error={}", content.getContentId(), e.getMessage());
        }

        // P0-3: ES 索引同步接线 — 发帖后投递索引消息
        try {
            messageProducer.sendEsIndexMessage(content.getContentId(), "INDEX");
        } catch (Exception e) {
            log.warn("ES索引消息投递失败: contentId={}, error={}", content.getContentId(), e.getMessage());
        }

        // P0-5: 图片异步机审 — 图文帖将图片送微信 mediaCheckAsync，回调不通过则下架
        if (Integer.valueOf(1).equals(content.getMediaType()) && StringUtils.hasText(content.getContentUrl())) {
            try {
                java.util.List<String> imageUrls = objectMapper.readValue(
                        content.getContentUrl(), new com.fasterxml.jackson.core.type.TypeReference<java.util.List<String>>() {});
                for (String imageUrl : imageUrls) {
                    if (StringUtils.hasText(imageUrl)) {
                        contentSecurityService.checkImageAsync(imageUrl, "content", content.getContentId(), content.getUserId());
                    }
                }
            } catch (Exception e) {
                log.warn("图片送审失败: contentId={}, error={}", content.getContentId(), e.getMessage());
            }
        }

        // P3: 业务指标 — 发帖计数 + 耗时记录
        businessMetrics.incrementContentPublished(String.valueOf(content.getContentType()));
        businessMetrics.stopPublishTimer(publishSample, String.valueOf(content.getContentType()));
        // ARCH-009: 发布内容发布事件，供 ES 索引同步、通知关注者等消费
        eventPublisher.publish(new ContentPublishedEvent(
                content.getContentId(), content.getUserId(),
                content.getSchoolId(), content.getTitle()));
        return content;
    }

    @Override
    public Page<Content> getHomeContents(int page, int pageSize, int schoolId,
                                          String plateId, String requestType,
                                          int contentType, String userId) {
        // BUG-2: 可见范围/关注流/拉黑过滤一律以 JWT 解出的身份为准。
        // userId 请求参数客户端可控（IDOR），Web 请求上下文中必须忽略，防止窥探他人"仅自己可见"帖子
        String viewerId = resolveViewerId(userId);
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Content::getContentState, ContentState.NORMAL.getCode())
               .eq(Content::getSchoolId, schoolId);
        // P0-4: 可见范围过滤 — 仅自己可见的帖子不进入公共信息流
        applyVisibilityFilter(wrapper, viewerId);

        // BUG-P2-4: 拉黑列表缓存到 Redis，消除每次首页查询的 N+1 DB 查询
        // 缓存 key: feige:block:list:{userId}，TTL 5 分钟
        // 拉黑/取消拉黑时由 BlockRecordService 主动删除缓存（或依赖 TTL 自动过期）
        if (StringUtils.hasText(viewerId)) {
            List<String> blockedUserIds = getBlockedUserIds(viewerId);
            if (!blockedUserIds.isEmpty()) {
                wrapper.notIn(Content::getUserId, blockedUserIds);
            }
        }

        // P1-7: 关注流 — 只显示关注用户的帖子
        if ("follow".equals(requestType)) {
            if (!StringUtils.hasText(viewerId)) {
                // 未登录用户无关注流，返回空
                return new Page<>(page, pageSize, 0);
            }
            // 从 Redis 缓存获取关注列表
            String followKey = "feige:follow:" + viewerId;
            Set<String> followingIds = null;
            try {
                followingIds = redisTemplate.opsForSet().members(followKey);
            } catch (Exception e) {
                log.warn("读取关注列表缓存失败: {}", e.getMessage());
            }
            // Redis 未命中时查 DB
            if (followingIds == null || followingIds.isEmpty()) {
                // 查 DB 关注列表
                List<String> dbFollowing = focusService.list(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.feige.service.domain.user.entity.Focus>()
                        .eq(com.feige.service.domain.user.entity.Focus::getUid, viewerId)
                        .select(com.feige.service.domain.user.entity.Focus::getTid))
                    .stream()
                    .map(com.feige.service.domain.user.entity.Focus::getTid)
                    .filter(StringUtils::hasText)
                    .collect(java.util.stream.Collectors.toList());
                if (dbFollowing.isEmpty()) {
                    return new Page<>(page, pageSize, 0);
                }
                followingIds = new java.util.HashSet<>(dbFollowing);
            }
            if (!followingIds.isEmpty()) {
                wrapper.in(Content::getUserId, followingIds);
            } else {
                return new Page<>(page, pageSize, 0);
            }
        }

        // FEAT-13: filter reward posts before pagination so total/hasMore stay correct.
        if ("reward".equals(requestType)) {
            wrapper.eq(Content::getHaveReward, 1);
        }

        if (StringUtils.hasText(plateId)) {
            wrapper.eq(Content::getPlateId, plateId);
        }
        if (contentType >= 0) {
            wrapper.eq(Content::getContentType, contentType);
        }

        // P1-10: 热度排序加时间衰减 — Reddit hot 式算法
        // hot_score = log10(upNum + 1) + (createTime - epoch) / 12h
        // 使用 SQL 表达式实现时间衰减排序，防止老帖霸榜
        if ("hot".equals(requestType)) {
            // P1-6: 热度公式v2 — 互动加权(赞1/评2/转3/读0.3) + 时间衰减，防老帖霸榜
            // 对标小红书CES/Reddit hot：评论转发权重高于点赞，读量低权重防刷
            wrapper.last("ORDER BY (LOG10(GREATEST(COALESCE(upNum,0) " +
                    "+ 2*COALESCE(commentNum,0) " +
                    "+ 3*COALESCE(forwardNum,0) " +
                    "+ 0.3*COALESCE(realReadNum,0), 0)+1) " +
                    "- TIMESTAMPDIFF(HOUR, createTime, NOW())/24.0) DESC");
        } else if ("recommend".equals(requestType)) {
            // P0-7: 服务端推荐流 — 互动加权(赞/评/转/读) + 新鲜度衰减 + 用户维度打散
            // 注: ai.ContentRecommendationService(协同过滤多路召回)依赖的 Redis 召回结构
            //     尚未由写路径维护，数据管道就绪前以此保证服务端推荐体验。
            int seed = StringUtils.hasText(viewerId) ? (viewerId.hashCode() & Integer.MAX_VALUE) % 100000 : 42;
            wrapper.last("ORDER BY (LOG10(GREATEST(COALESCE(upNum,0),0)+1) " +
                    "+ 1.5*LOG10(GREATEST(COALESCE(commentNum,0),0)+1) " +
                    "+ 0.5*LOG10(GREATEST(COALESCE(forwardNum,0),0)+1) " +
                    "+ 0.3*LOG10(GREATEST(COALESCE(realReadNum,0),0)+1) " +
                    "- TIMESTAMPDIFF(HOUR, createTime, NOW())/24.0 " +
                    "+ RAND(" + seed + ")*0.05) DESC");
        } else if ("essence".equals(requestType)) {
            wrapper.orderByDesc(Content::getRealReadNum);
        } else {
            wrapper.orderByDesc(Content::getCreateTime); // 默认最新
        }

        Page<Content> result = page(new Page<>(page, pageSize), wrapper);
        // P2-14: 匿名/树洞模式 — 隐藏匿名帖作者身份
        if (result.getRecords() != null) {
            for (Content c : result.getRecords()) {
                if (c.getContentType() == 2) {
                    c.setUserId("anonymous");
                }
            }
        }
        return result;
    }

    /**
     * P0-3 跨校广场: 浏览目标学校的公开帖子。
     * 与 getHomeContents 的差异:
     *  1. schoolId 由调用方（Controller）解析：requestType=cross 时允许客户端指定目标学校，
     *     JWT schoolId 仅作为未传参时的默认值；
     *  2. 只返回完全公开内容（visibleRange=0）——即使浏览者就是帖主本人，
     *     跨校/他校语境下也不放行"仅自己可见"帖子，防止私密内容越权泄露；
     *  3. 拉黑过滤保留（浏览者不应看到自己拉黑的人）；
     *  4. schoolId<=0 时返回空页（防呆：未登录且未指定学校时不能全库遍历）。
     */
    @Override
    public Page<Content> getCrossContents(int page, int pageSize, int schoolId,
                                          String plateId, int contentType, String userId) {
        if (schoolId <= 0) {
            return new Page<>(page, pageSize, 0);
        }
        String viewerId = resolveViewerId(userId);
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Content::getContentState, ContentState.NORMAL.getCode())
               .eq(Content::getSchoolId, schoolId)
               // 跨校只看完全公开内容
               .eq(Content::getVisibleRange, 0);
        if (StringUtils.hasText(viewerId)) {
            List<String> blockedUserIds = getBlockedUserIds(viewerId);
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
        wrapper.orderByDesc(Content::getCreateTime);
        Page<Content> result = page(new Page<>(page, pageSize), wrapper);
        // P2-14: 匿名/树洞模式 — 隐藏匿名帖作者身份
        if (result.getRecords() != null) {
            for (Content c : result.getRecords()) {
                if (c.getContentType() == 2) {
                    c.setUserId("anonymous");
                }
            }
        }
        return result;
    }

    /**
     * P1-9: 正文@提及解析 — 匹配 @昵称（2-20个中英文字符），查到用户则发 MENTION 通知
     * 与评论区 parseMentionsAndNotify 保持同一规则
     */
    private void parseMentionsAndNotify(String text, String fromUserId, String contentId) {
        if (!StringUtils.hasText(text)) return;

        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("@([\\u4e00-\\u9fa5a-zA-Z0-9_]{2,20})");
        java.util.regex.Matcher matcher = pattern.matcher(text);

        java.util.Set<String> notifiedUsers = new java.util.HashSet<>();
        while (matcher.find()) {
            String nickName = matcher.group(1);
            try {
                com.feige.service.domain.user.entity.User mentionedUser = userService.getOne(
                        new LambdaQueryWrapper<com.feige.service.domain.user.entity.User>()
                                .eq(com.feige.service.domain.user.entity.User::getNickName, nickName)
                                .last("LIMIT 1"));
                if (mentionedUser != null && !mentionedUser.getUserId().equals(fromUserId)
                        && notifiedUsers.add(mentionedUser.getUserId())) {
                    messageProducer.sendNotification(com.feige.service.mq.NotificationMessage.builder()
                            .type(com.feige.service.mq.NotificationMessage.NotificationType.MENTION)
                            .toUserId(mentionedUser.getUserId())
                            .fromUserId(fromUserId)
                            .title("有人@提到了你")
                            .content(text.length() > 200 ? text.substring(0, 200) : text)
                            .bizId(contentId)
                            .build());
                    log.info("正文@提及通知已发送: from={}, to={}, nickName={}", fromUserId, mentionedUser.getUserId(), nickName);
                }
            } catch (Exception e) {
                log.warn("@提及用户查询失败: nickName={}, error={}", nickName, e.getMessage());
            }
        }
    }

    /**
     * P0-4: 可见范围过滤 — visibleRange 非 0（仅自己可见）的帖子仅作者本人可见
     * 未登录用户只能看到公开帖子
     */
    private void applyVisibilityFilter(LambdaQueryWrapper<Content> wrapper, String viewerUserId) {
        if (StringUtils.hasText(viewerUserId)) {
            wrapper.and(w -> w.eq(Content::getVisibleRange, 0)
                    .or().eq(Content::getUserId, viewerUserId));
        } else {
            wrapper.eq(Content::getVisibleRange, 0);
        }
    }

    /**
     * BUG-2: 解析查看者身份 — 可见范围/关注流/拉黑过滤一律以 JWT 解出的身份为准。
     * userId 请求参数客户端可控，Web 请求上下文中必须忽略（SecurityUtils 读取的是
     * JwtAuthenticationFilter 从验签后的 JWT 写入的 request attribute）；
     * 仅在无请求上下文（内部任务/单元测试直调）时回退使用入参，保持非 Web 调用方兼容。
     */
    private String resolveViewerId(String paramUserId) {
        if (org.springframework.web.context.request.RequestContextHolder.getRequestAttributes() != null) {
            return com.feige.common.security.SecurityUtils.getCurrentUserId();
        }
        return paramUserId;
    }

    /**
     * BUG-P2-4: 获取被拉黑用户列表（Redis 缓存，TTL 5 分钟）
     * 缓存 miss 时查询 DB 并写入缓存；缓存 hit 时直接返回 Redis Set
     */
    private List<String> getBlockedUserIds(String userId) {
        String blockCacheKey = "feige:block:list:" + userId;
        try {
            // 检查缓存是否存在
            Boolean hasKey = redisTemplate.hasKey(blockCacheKey);
            if (Boolean.TRUE.equals(hasKey)) {
                // 缓存命中，直接返回 Redis Set 成员
                Set<String> cached = redisTemplate.opsForSet().members(blockCacheKey);
                if (cached != null) {
                    return cached.stream().filter(StringUtils::hasText).toList();
                }
            }
            // 缓存未命中，查询 DB
            List<String> blockedUserIds = blockRecordService.list(
                    new LambdaQueryWrapper<BlockRecord>()
                            .eq(BlockRecord::getUserId, userId)
                            .select(BlockRecord::getTargetId))
                    .stream()
                    .map(BlockRecord::getTargetId)
                    .filter(StringUtils::hasText)
                    .toList();
            // 写入缓存
            if (!blockedUserIds.isEmpty()) {
                redisTemplate.opsForSet().add(blockCacheKey,
                        blockedUserIds.toArray(new String[0]));
            } else {
                // 空列表也写入一个标记，防止缓存穿透
                redisTemplate.opsForSet().add(blockCacheKey, "__empty_marker__");
            }
            redisTemplate.expire(blockCacheKey, Duration.ofMinutes(5));
            return blockedUserIds;
        } catch (Exception e) {
            log.warn("拉黑列表缓存读取失败，降级为 DB 查询: userId={}, error={}", userId, e.getMessage());
            // 降级: 直接查询 DB
            return blockRecordService.list(
                    new LambdaQueryWrapper<BlockRecord>()
                            .eq(BlockRecord::getUserId, userId)
                            .select(BlockRecord::getTargetId))
                    .stream()
                    .map(BlockRecord::getTargetId)
                    .filter(StringUtils::hasText)
                    .toList();
        }
    }

    @Override
    public Content getContentById(String contentId) {
        // 兼容旧接口: 不查询点赞/收藏状态
        return getContentById(contentId, null);
    }

    @Override
    public Content getContentById(String contentId, String userId) {
        // V2: 尝试从 Redis 缓存读取基础内容（不含用户点赞/收藏状态）
        Content content = loadContentBase(contentId);

        // BUG-P2-13: 查询当前用户的点赞/收藏状态
        if (StringUtils.hasText(userId)) {
            String likeKey = "feige:like:content:" + contentId;
            String collectKey = "feige:collect:content:" + contentId;
            content.setLiked(Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(likeKey, userId)));
            content.setCollected(Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(collectKey, userId)));
        } else {
            content.setLiked(false);
            content.setCollected(false);
        }

        // P0-4: 可见范围校验 — 仅自己可见的帖子对非作者返回 404（含未登录访问）
        if (content.getVisibleRange() != 0
                && (userId == null || !userId.equals(content.getUserId()))) {
            throw new BusinessException(ErrorCode.CONTENT_NOT_FOUND);
        }

        // 审计P1修复: 匿名帖详情对非作者掩码作者身份——列表流统一掩码(contentType==2 →
        // "anonymous")而详情端点漏掩，任何用户打开树洞帖详情即可经 userId→getProfile 拿到
        // 真实昵称头像，匿名承诺被击穿。作者本人保留真实身份以便管理(编辑/删除)自己的帖子。
        if (content.getContentType() == 2
                && !(userId != null && userId.equals(content.getUserId()))) {
            content.setUserId("anonymous");
        }

        // 增加阅读量 (Redis缓存，定时同步)
        // BUG-P2-3: 使用 Redis INCR + 每 10 次同步 DB（已有实现）
        // 建议: Redis 配置 AOF appendfsync everysec，确保 1 秒内数据不丢失
        //       在 redis.conf 中设置: appendonly yes, appendfsync everysec
        // BUG-15: 读数递增只保留在真正的详情浏览入口（详情端点走本方法），
        //         内部读取（ES 索引/热帖过滤/评论通知）走 getContentDetail → loadContentBase，不再刷阅读量
        incrementViewCount(contentId);
        return content;
    }

    /**
     * BUG-15: 无副作用的帖子基础读取（缓存 + DB + 可见性前置加载）。
     * 缓存 miss 时查 DB 并回写缓存；查不到（已删除/已下架）抛 404。
     */
    private Content loadContentBase(String contentId) {
        String detailCacheKey = "content:detail:base:" + contentId;
        Content content = null;
        try {
            String cached = redisTemplate.opsForValue().get(detailCacheKey);
            if (cached != null) {
                content = objectMapper.readValue(cached, Content.class);
            }
        } catch (Exception e) {
            log.warn("读取内容缓存失败: {}", e.getMessage());
        }

        if (content == null) {
            // 安全修复(13.5.2): 过滤已下架帖子，仅返回正常状态的帖子
            content = getOne(new LambdaQueryWrapper<Content>()
                    .eq(Content::getContentId, contentId)
                    .eq(Content::getContentState, ContentState.NORMAL.getCode()));
            if (content == null) {
                throw new BusinessException(ErrorCode.CONTENT_NOT_FOUND);
            }

            // V2: 写入缓存（5分钟过期）
            try {
                redisTemplate.opsForValue().set(detailCacheKey,
                    objectMapper.writeValueAsString(content),
                    Duration.ofMinutes(5));
            } catch (Exception e) {
                log.warn("写入内容缓存失败: {}", e.getMessage());
            }
        }
        return content;
    }

    /**
     * BUG-15: 阅读量递增（Redis INCR，每 10 次回写 DB）
     */
    private void incrementViewCount(String contentId) {
        String viewKey = "feige:content:views:" + contentId;
        Long viewCount = redisTemplate.opsForValue().increment(viewKey);
        if (viewCount != null && viewCount == 1) {
            redisTemplate.expire(viewKey, Duration.ofDays(7));
        }
        // 每10次阅读同步一次到DB，减少DB压力
        // Bug修复: 使用COALESCE防止NULL+10=NULL（旧记录read_num可能为NULL）
        if (viewCount != null && viewCount % 10 == 0) {
            lambdaUpdate().eq(Content::getContentId, contentId)
                    .setSql("readNum = COALESCE(readNum, 0) + 10")
                    .update();
        }
    }

    @Override
    public Page<Content> getHistoryContents(int page, int pageSize, int schoolId,
                                             String requestType, int contentType,
                                             int duration, String userId) {
        // SEC-014/SVC-021修复: schoolId<=0时返回空结果，防止跨校泄露
        if (schoolId <= 0) {
            return new Page<>(page, pageSize, 0);
        }
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Content::getContentState, ContentState.NORMAL.getCode());
        wrapper.eq(Content::getSchoolId, schoolId);
        // P0-4: 可见范围过滤 — 仅自己可见的帖子不进入公共列表
        // BUG-2: 以 JWT 身份为准，忽略客户端可控的 userId 参数
        applyVisibilityFilter(wrapper, resolveViewerId(userId));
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

    /**
     * BUG-P1-4: 搜索帖子 — ES 优先，MySQL LIKE 降级
     * ES 可用时使用 ES 全文搜索（支持分词、相关度排序），
     * ES 不可用或查询失败时降级为 MySQL LIKE 搜索。
     */
    @Override
    public Page<Content> searchContents(int page, int pageSize, int schoolId,
                                        String keyword, int contentType, String userId) {
        // BUG-2: 查看者身份以 JWT 为准，忽略客户端可控的 userId 参数
        String viewerId = resolveViewerId(userId);
        // 尝试 ES 搜索
        if (StringUtils.hasText(keyword) && esSearchService.isAvailable()) {
            try {
                List<Content> esResults = esSearchService.search(
                        keyword, schoolId, (page - 1) * pageSize, pageSize, null);
                if (esResults != null && !esResults.isEmpty()) {
                    // BUG-3 修复: ES 索引不含 visibleRange 字段（反序列化恒为 0），
                    // 结果内字段判断形同虚设。改为按 contentId 批量回查 DB，
                    // 以 DB 的 visibleRange/userId/contentState 做权威可见性过滤，
                    // 并用 DB 权威数据替换 ES 反序列化结果（顺带消除索引滞后脏读）。
                    List<Content> filtered = filterVisible(esResults, viewerId);
                    if (filtered.isEmpty()) {
                        Page<Content> emptyPage = new Page<>(page, pageSize);
                        emptyPage.setTotal(0);
                        return emptyPage;
                    }
                    esResults = filtered;
                    // ES 返回结果，转换为 Page 对象
                    Page<Content> resultPage = new Page<>(page, pageSize);
                    resultPage.setRecords(esResults);
                    // 如果结果数小于 pageSize，说明是最后一页
                    if (esResults.size() < pageSize) {
                        resultPage.setTotal((long) (page - 1) * pageSize + esResults.size());
                    } else {
                        // 性能审计 A-P1-3/第6项: ES 命中整页时不再回退 MySQL LIKE count
                        // （title+contentText TEXT 大列全表扫描，代价高于搜索本身）。
                        // EsSearchService 接口只返回 List 无 total，改为可估计 total:
                        // (page-1)*pageSize + 本页条数 + 1，语义为"至少还有下一页"；
                        // 若实际无更多页，下一页返回空由前端 hasMore 自然终止。
                        resultPage.setTotal((long) (page - 1) * pageSize + esResults.size() + 1);
                    }
                    log.debug("ES搜索成功: keyword={}, results={}", keyword, esResults.size());
                    businessMetrics.incrementContentSearch("es");
                    return resultPage;
                }
                // ES 返回空结果，说明确实没有匹配，直接返回空页
                if (esResults != null) {
                    Page<Content> emptyPage = new Page<>(page, pageSize);
                    emptyPage.setTotal(0);
                    return emptyPage;
                }
            } catch (Exception e) {
                log.warn("ES搜索失败，降级为MySQL LIKE搜索: keyword={}, error={}", keyword, e.getMessage());
            }
        }

        // 降级: MySQL LIKE 搜索
        log.debug("MySQL LIKE搜索(降级): keyword={}, schoolId={}", keyword, schoolId);
        businessMetrics.incrementContentSearch("mysql");
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Content::getContentState, ContentState.NORMAL.getCode())
               .eq(Content::getSchoolId, schoolId);
        // P0-4: 可见范围过滤 — 仅自己可见的帖子不进入搜索结果
        applyVisibilityFilter(wrapper, viewerId);

        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like(Content::getTitle, keyword)
                    .or().like(Content::getContentText, keyword));
        }
        if (contentType >= 0) {
            wrapper.eq(Content::getContentType, contentType);
        }

        wrapper.orderByDesc(Content::getCreateTime);
        // 性能审计 A-P1-3/第6项: LIKE 降级的 total COUNT 需扫 contentText TEXT 大列且
        // 前缀通配必全表扫 — total 缓存 60s；命中时 Page searchCount=false 只取记录不发 COUNT
        String totalKey = searchTotalCacheKey(schoolId, viewerId, contentType, keyword);
        try {
            String cachedTotal = redisTemplate.opsForValue().get(totalKey);
            if (StringUtils.hasText(cachedTotal)) {
                Page<Content> cachedResult = page(new Page<>(page, pageSize, false), wrapper);
                cachedResult.setTotal(Long.parseLong(cachedTotal));
                return cachedResult;
            }
        } catch (Exception e) {
            log.warn("读取搜索total缓存失败: {}", e.getMessage());
        }
        Page<Content> resultPage = page(new Page<>(page, pageSize), wrapper);
        try {
            redisTemplate.opsForValue().set(totalKey, String.valueOf(resultPage.getTotal()),
                    java.time.Duration.ofSeconds(60));
        } catch (Exception e) {
            log.warn("写入搜索total缓存失败: {}", e.getMessage());
        }
        return resultPage;
    }

    /**
     * 搜索 total 缓存键（性能审计 A-P1-3/第6项）。
     * 维度: schoolId + viewer（可见范围口径）+ contentType + keyword 摘要；TTL 60s 由调用方设置。
     */
    private String searchTotalCacheKey(int schoolId, String viewerId, int contentType, String keyword) {
        String viewer = StringUtils.hasText(viewerId) ? viewerId : "anon";
        String kwDigest = org.springframework.util.DigestUtils.md5DigestAsHex(
                (keyword == null ? "" : keyword).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return "search:content:total:" + schoolId + ":" + viewer + ":" + contentType + ":" + kwDigest;
    }

    @Override
    public Page<Content> getUserContents(int page, int pageSize, String userId, int schoolId) {
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Content::getUserId, userId)
               .ne(Content::getContentState, ContentState.TAKEN_DOWN.getCode());

        // BUG-5 修复: 主页帖子接口此前不过滤"仅自己可见"帖，任何人可翻看他人私密帖。
        // 查看者身份以 JWT 为准（客户端参数不可信）：非本人访问仅展示公开正常帖
        //（过滤 visibleRange!=0、FOLDED、PENDING_REVIEW）；本人访问保留原有可见范围。
        String viewer = resolveViewerId(null);
        boolean selfViewing = viewer != null && viewer.equals(userId);
        if (!selfViewing) {
            wrapper.eq(Content::getContentState, ContentState.NORMAL.getCode())
                   .eq(Content::getVisibleRange, 0);
        }

        // SVC-021/SEC-014修复: 统一 schoolId > 0 时才过滤，schoolId<=0不过滤（查自己的帖子允许跨校）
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
        doDeleteContent(contentId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteContentByModerator(String contentId, String operatorId) {
        // BUG-8 修复: 版主删除端点先校验"调用者是板块版主"，原 deleteContent 又要求
        // "调用者是帖主"，版主 ≠ 帖主导致该端点必然 403。此受信任重载跳过作者校验，
        // 仅供已在上层完成版主/管理员鉴权的路径调用（operatorId 仅作审计日志）。
        Content content = getById(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.CONTENT_NOT_FOUND);
        }
        log.info("版主删除帖子: contentId={}, moderator={}", contentId, operatorId);
        doDeleteContent(contentId, operatorId);
    }

    /**
     * BUG-8: 删除帖子公共实现（状态置为已下架 + 清缓存 + ES 删除消息），不做操作人权限校验。
     */
    private void doDeleteContent(String contentId, String operatorId) {
        // SVC-033修复: 使用LambdaUpdateWrapper只更新目标字段，避免updateById覆盖其他字段
        update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Content>()
                .eq(Content::getContentId, contentId)
                .set(Content::getContentState, ContentState.TAKEN_DOWN.getCode())
                .set(Content::getUpdateTime, LocalDateTime.now()));
        log.info("帖子删除成功: contentId={}, userId={}", contentId, operatorId);

        // Bug #138: 删除帖子时清除Redis缓存
        clearContentCache(contentId);

        // P3: 业务指标 — 帖子删除计数
        businessMetrics.incrementContentDeleted();
        // P0-3: ES 索引同步接线 — 删帖时投递删除消息
        try {
            messageProducer.sendEsIndexMessage(contentId, "DELETE");
        } catch (Exception e) {
            log.warn("ES索引删除消息投递失败: contentId={}, error={}", contentId, e.getMessage());
        }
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

        // Bug #139: 状态变更时清除Redis缓存
        clearContentCache(contentId);

        // P0-3: ES 索引同步接线 — 下架/恢复时同步 ES 索引
        try {
            if (state == ContentState.TAKEN_DOWN.getCode()) {
                // 下架 → 从 ES 删除
                messageProducer.sendEsIndexMessage(contentId, "DELETE");
            } else if (state == ContentState.NORMAL.getCode()) {
                // 恢复正常 → 重新索引
                messageProducer.sendEsIndexMessage(contentId, "INDEX");
            }
        } catch (Exception e) {
            log.warn("ES索引状态同步消息投递失败: contentId={}, state={}, error={}", contentId, state, e.getMessage());
        }
    }

    @Override
    public void likeContent(String contentId, String userId) {
        // P3: 业务指标 — 点赞计数
        businessMetrics.incrementContentLiked();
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
            // SVC-016修复: 限流触发时拋出友好提示而非硬异常
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "操作太频繁了，请稍后再试");
        }

        // 安全修复: 使用Lua脚本保证原子性 — isMember+add/remove 不可分割
        String likeKey = "feige:like:content:" + contentId;
        // #178修复: 将变更的 contentId 加入脏标记集合，定时同步直接读取，避免 SCAN
        redisTemplate.opsForSet().add("feige:like:dirty", contentId);
        // V2复审修复(V2-D2-02): 取消至空集时原子写入清空墓碑键（KEYS[2]），供同步侧区分合法清空与数据丢失
        Long result = redisTemplate.execute(
                TOGGLE_LIKE_SCRIPT,
                List.of(likeKey, LIKE_SET_TOMBSTONE_PREFIX + contentId),
                userId, String.valueOf(LIKE_SET_TOMBSTONE_TTL_SECONDS)
        );

        if (result != null && result == 1) {
            // 新增点赞
            // Bug #145: 使用原子SQL递增点赞数
            lambdaUpdate().eq(Content::getContentId, contentId)
                    .setSql("upNum = upNum + 1")
                    .update();
            // P1-5: 每日任务埋点 — 点赞任务（仅新增点赞计数）
            if (taskProgressService != null) {
                taskProgressService.track(userId, com.feige.service.domain.social.service.TaskProgressService.TASK_LIKE);
            }
            // Bug #136: 匿名帖(contentType==2)跳过点赞通知
            try {
                Content content = getById(contentId);
                if (content != null && !content.getUserId().equals(userId)
                        && content.getContentType() != 2) {
                    messageProducer.sendNotification(NotificationMessage.builder()
                            .type(NotificationMessage.NotificationType.LIKE)
                            .toUserId(content.getUserId())
                            .fromUserId(userId)
                            .title("你的帖子收到了一个赞")
                            .content(content.getTitle() != null && content.getTitle().length() > 200 ? content.getTitle().substring(0, 200) : content.getTitle())
                            .bizId(contentId)
                            .build());
                }
            } catch (Exception e) {
                log.warn("帖子点赞通知发送失败: contentId={}, userId={}, error={}", contentId, userId, e.getMessage());
            }
        } else {
            // 取消点赞 — 修复 Bug-H6: 使用 GREATEST 防止点赞数为负数
            lambdaUpdate().eq(Content::getContentId, contentId)
                    .setSql("upNum = GREATEST(0, upNum - 1)")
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
    public Page<Content> pageContents(int page, int size, Integer plateId, Integer schoolId,
                                       String keyword, String sort, Integer state) {
        // 管理端查询：可按状态过滤，覆盖待审核/已下架等非公开内容
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<Content>()
                .eq(state != null, Content::getContentState, state)
                .like(keyword != null && !keyword.isEmpty(), Content::getTitle, keyword)
                .orderByDesc(Content::getCreateTime);
        return this.page(new Page<>(page, size), wrapper);
    }

    @Override
    public Content getContentDetail(String id) {
        // P3: 业务指标 — 帖子查看计数
        businessMetrics.incrementContentViewed();
        // BUG-15: 兼容旧接口改为无副作用读取 — 不再递增阅读量。
        // 本方法被 ES 索引同步(EsIndexConsumer)、评论通知、版主操作等内部路径复用，
        // 原实现经 getContentById 每次调用无条件 +1 阅读量，系统性污染 readNum 统计。
        // 阅读量递增仅保留在详情浏览入口 getContentById(contentId, userId)。
        Content content = loadContentBase(id);
        // P0-4: 可见范围校验 — 无查看者上下文，仅自己可见帖一律 404
        if (content.getVisibleRange() != 0) {
            throw new BusinessException(ErrorCode.CONTENT_NOT_FOUND);
        }
        // P2-14: 匿名/树洞模式 — 隐藏作者身份
        if (content.getContentType() == 2) {
            content.setUserId("anonymous");
        }
        return content;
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
        // 审计P1修复: 收藏同样写入脏标记集合——syncLikeRecordsToDb 按脏集合遍历（对每个
        // contentId 同步点赞+收藏两类记录），生产中脏集合几乎恒非空、SCAN 降级永不触发，
        // 收藏不写脏标记时纯收藏记录将永不落库："我的收藏"查不到、Redis 故障即整体蒸发
        redisTemplate.opsForSet().add("feige:like:dirty", contentId);
        // V2复审修复(V2-D2-02): 取消至空集时原子写入清空墓碑键（KEYS[2]），供同步侧区分合法清空与数据丢失
        Long result = redisTemplate.execute(
                COLLECT_TOGGLE_SCRIPT,
                List.of(collectKey, COLLECT_SET_TOMBSTONE_PREFIX + contentId),
                userId, String.valueOf(LIKE_SET_TOMBSTONE_TTL_SECONDS)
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

    // ============ BUG-P2-1: 点赞/收藏 Redis→DB 定时同步 ============

    /**
     * BUG-P2-1: 每 5 分钟将 Redis Set 中的点赞/收藏数据批量同步到 DB 表 bbs_like_record
     * 防止 Redis 重启后点赞/收藏数据丢失（用户可重复点赞/收藏）
     *
     * 同步逻辑:
     * 1. 扫描 Redis 中所有 feige:like:content:* 和 feige:collect:content:* 的 key
     * 2. 对每个 key，获取 Redis Set 成员（当前点赞/收藏用户列表）
     * 3. 与 DB 记录对比: 新增缺失记录，删除多余记录（取消点赞/收藏的）
     */
    @Scheduled(fixedDelay = 300000) // 5 分钟
    @net.javacrumbs.shedlock.spring.annotation.SchedulerLock(name = "syncLikeRecords", lockAtMostFor = "PT5M", lockAtLeastFor = "PT1M")
    public void syncLikeRecordsToDb() {
        try {
            // #178修复: 从脏标记集合获取需要同步的 contentId，避免 SCAN 全量扫描
            Set<String> dirtyContentIds = redisTemplate.opsForSet().members("feige:like:dirty");
            if (dirtyContentIds == null || dirtyContentIds.isEmpty()) {
                // 降级: 如无脏标记则使用 SCAN（向后兼容）
                int likeSynced = syncRedisSetToDb("feige:like:content:", 0);
                int collectSynced = syncRedisSetToDb("feige:collect:content:", 1);
                if (likeSynced > 0 || collectSynced > 0) {
                    log.info("点赞/收藏记录同步完成(SCAN降级): 点赞 {} 条, 收藏 {} 条", likeSynced, collectSynced);
                }
                return;
            }
            int likeSynced = 0;
            int collectSynced = 0;
            for (String contentId : dirtyContentIds) {
                boolean likeOk = syncSingleContentLikeRecords(contentId, 0);
                boolean collectOk = syncSingleContentLikeRecords(contentId, 1);
                if (likeOk) {
                    likeSynced++;
                }
                if (collectOk) {
                    collectSynced++;
                }
                // BUG-10 修复: 处理成功后逐个 SREM 脏标记成员，而非整键 DELETE。
                // 原实现在同步期间新产生的点赞/取消会重新 SADD 同一 contentId，
                // 随整键删除一起被清掉，导致该次变更永久丢失。
                if (likeOk && collectOk) {
                    redisTemplate.opsForSet().remove("feige:like:dirty", contentId);
                }
            }
            if (likeSynced > 0 || collectSynced > 0) {
                log.info("点赞/收藏记录同步完成(脏标记): 点赞 {} 帖, 收藏 {} 帖", likeSynced, collectSynced);
            }
        } catch (Exception e) {
            log.error("同步点赞/收藏记录到DB失败", e);
        }
    }

    /** V2复审修复(V2-D2-02): 清空墓碑键 — recordType: 0=点赞 1=收藏 */
    private String likeSetTombstoneKey(int recordType, String contentId) {
        return (recordType == 0 ? LIKE_SET_TOMBSTONE_PREFIX : COLLECT_SET_TOMBSTONE_PREFIX) + contentId;
    }

    /**
     * #178修复: 同步单个 contentId 的点赞/收藏记录到 DB
     * 直接从 Redis Set 获取用户列表，无需 SCAN
     * @param contentId 帖子ID
     * @param recordType 记录类型: 0=点赞, 1=收藏
     * @return true=同步流程完成（含"键不存在但有墓碑"的空集对账），false=异常或疑似数据丢失（保留脏标记待重试/告警）
     */
    private boolean syncSingleContentLikeRecords(String contentId, int recordType) {
        String keyPrefix = recordType == 0 ? "feige:like:content:" : "feige:collect:content:";
        String key = keyPrefix + contentId;
        try {
            // V2复审修复(V2-D2-02): Redis Set 移除最后一个成员时键会被自动删除 —— 键不存在≠数据丢失。
            // 原实现对键不存在一律"跳过DB删除+告警"，导致"最后一个点赞/收藏者取消"这一常见操作
            // 永远无法清理 DB 记录（getLikeList/getCollectList 以 bbs_like_record 为事实源 → 幽灵数据回流）。
            // 取消路径在"合法清空"时会原子写入墓碑键，据此区分两种场景:
            //   墓碑存在 → 按空集正常对账（删除 DB 中已取消记录）；
            //   墓碑不存在 → 才视为疑似 Redis 数据丢失，跳过 DB 删除并保留脏标记持续告警。
            Set<String> redisUserIds;
            if (!Boolean.TRUE.equals(redisTemplate.hasKey(key))) {
                String tombstoneKey = likeSetTombstoneKey(recordType, contentId);
                if (Boolean.TRUE.equals(redisTemplate.hasKey(tombstoneKey))) {
                    log.info("Redis点赞/收藏键已清空(存在墓碑，判定为合法取消): key={}, tombstone={}", key, tombstoneKey);
                    redisUserIds = Collections.emptySet();
                } else {
                    // 疑似 Redis 数据丢失（无墓碑佐证）：保留脏标记(return false)持续告警，待人工核查
                    log.warn("Redis点赞/收藏键不存在且无清空墓碑，疑似Redis数据丢失，跳过DB删除以保护备份数据(需人工核查): key={}", key);
                    return false;
                }
            } else {
                redisUserIds = redisTemplate.opsForSet().members(key);
                if (redisUserIds == null) {
                    redisUserIds = Collections.emptySet();
                }
            }
            // 查询 DB 中已有的记录
            List<LikeRecord> dbRecords = likeRecordMapper.selectList(
                    new LambdaQueryWrapper<LikeRecord>()
                            .eq(LikeRecord::getContentId, contentId)
                            .eq(LikeRecord::getRecordType, recordType));
            Set<String> dbUserIds = dbRecords.stream()
                    .map(LikeRecord::getUserId)
                    .collect(Collectors.toSet());
            // 新增缺失记录
            for (String userId : redisUserIds) {
                if (!dbUserIds.contains(userId)) {
                    try {
                        LikeRecord record = new LikeRecord();
                        record.setContentId(contentId);
                        record.setUserId(userId);
                        record.setRecordType(recordType);
                        record.setCreateTime(LocalDateTime.now());
                        likeRecordMapper.insert(record);
                    } catch (DuplicateKeyException ignored) {
                        // 并发重复插入，忽略
                    }
                }
            }
            // 删除多余记录（取消点赞/收藏的）
            for (LikeRecord dbRecord : dbRecords) {
                if (!redisUserIds.contains(dbRecord.getUserId())) {
                    likeRecordMapper.deleteById(dbRecord.getId());
                }
            }
            return true;
        } catch (Exception e) {
            log.warn("同步单个帖子点赞/收藏记录失败: contentId={}, error={}", contentId, e.getMessage());
            return false;
        }
    }

    /**
     * 将 Redis Set 数据同步到 DB LikeRecord 表（降级路径：使用 SCAN）
     * @param keyPrefix Redis key 前缀 (如 "feige:like:content:")
     * @param recordType 记录类型: 0=点赞, 1=收藏
     * @return 同步的记录数
     */
    private int syncRedisSetToDb(String keyPrefix, int recordType) {
        // 性能优化: 使用 SCAN 替代 keys()，避免阻塞 Redis
        // SCAN 是非阻塞的游标式迭代，不会对 Redis 性能造成影响
        Set<String> keys = new HashSet<>();
        ScanOptions options = ScanOptions.scanOptions().match(keyPrefix + "*").count(100).build();
        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            while (cursor.hasNext()) {
                keys.add(cursor.next());
            }
        } catch (Exception e) {
            log.warn("SCAN 扫描 Redis keys 失败: prefix={}, error={}", keyPrefix, e.getMessage());
            return 0;
        }
        if (keys.isEmpty()) {
            return 0;
        }

        int syncedCount = 0;
        for (String key : keys) {
            try {
                String contentId = key.substring(keyPrefix.length());
                // V2复审修复(V2-D2-02): SCAN 刚枚举到该键 → 现在不存在说明刚被清空(最后成员取消是正常操作)。
                // 有清空墓碑则按空集正常对账；无墓碑才保持保护性跳过（疑似 Redis 数据丢失）。
                if (!Boolean.TRUE.equals(redisTemplate.hasKey(key))) {
                    String tombstoneKey = likeSetTombstoneKey(recordType, contentId);
                    if (!Boolean.TRUE.equals(redisTemplate.hasKey(tombstoneKey))) {
                        log.warn("Redis点赞/收藏键不存在且无清空墓碑，跳过该key同步以保护备份数据: key={}", key);
                        continue;
                    }
                    log.info("Redis点赞/收藏键已清空(存在墓碑，判定为合法取消): key={}, tombstone={}", key, tombstoneKey);
                }
                Set<String> redisUserIds = redisTemplate.opsForSet().members(key);
                if (redisUserIds == null) {
                    redisUserIds = Collections.emptySet();
                }

                // 查询 DB 中已有的记录
                List<LikeRecord> dbRecords = likeRecordMapper.selectList(
                        new LambdaQueryWrapper<LikeRecord>()
                                .eq(LikeRecord::getContentId, contentId)
                                .eq(LikeRecord::getRecordType, recordType));
                Set<String> dbUserIds = dbRecords.stream()
                        .map(LikeRecord::getUserId)
                        .collect(Collectors.toSet());

                // 新增: Redis 中有但 DB 中没有的
                Set<String> toInsert = new java.util.HashSet<>(redisUserIds);
                toInsert.removeAll(dbUserIds);
                for (String userId : toInsert) {
                    if (!StringUtils.hasText(userId)) continue;
                    LikeRecord record = new LikeRecord();
                    record.setId(IdUtils.generateOrderedId());
                    record.setUserId(userId);
                    record.setContentId(contentId);
                    record.setRecordType(recordType);
                    record.setCreateTime(LocalDateTime.now());
                    try {
                        likeRecordMapper.insert(record);
                        syncedCount++;
                    } catch (DuplicateKeyException e) {
                        // 并发场景: 已被其他线程插入，幂等忽略
                    }
                }

                // 删除: DB 中有但 Redis 中没有的（取消点赞/收藏的）
                Set<String> toDelete = new java.util.HashSet<>(dbUserIds);
                toDelete.removeAll(redisUserIds);
                if (!toDelete.isEmpty()) {
                    likeRecordMapper.delete(new LambdaQueryWrapper<LikeRecord>()
                            .eq(LikeRecord::getContentId, contentId)
                            .eq(LikeRecord::getRecordType, recordType)
                            .in(LikeRecord::getUserId, toDelete));
                    syncedCount += toDelete.size();
                }
            } catch (Exception e) {
                log.warn("同步单个帖子点赞记录失败: key={}, error={}", key, e.getMessage());
            }
        }
        return syncedCount;
    }

    // ============ 话题/标签系统 (BUG-P2-5) ============

    @Override
    public Page<Content> searchByTopicTag(int page, int pageSize, int schoolId, String tag) {
        if (!StringUtils.hasText(tag)) {
            return new Page<>(page, pageSize);
        }
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<Content>()
                .eq(Content::getSchoolId, schoolId)
                .eq(Content::getContentState, 0)
                // BUG-18 修复: LIKE '%tag%' 无词边界，子串误命中（"考"命中"考研,实习"）。
                // 改为按逗号分隔整体匹配：CONCAT(',', normalized, ',') LIKE '%,tag,%'，{0} 参数化无注入
                .apply("CONCAT(',', REPLACE(topicTags, ' ', ''), ',') LIKE CONCAT('%,', {0}, ',%')", tag.trim())
                .orderByDesc(Content::getCreateTime);
        return this.page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    public List<String> getHotTopicTags(int schoolId, int limit) {
        if (limit <= 0) limit = 10;
        if (limit > 50) limit = 50;

        // 从Redis缓存获取热门话题
        String cacheKey = "feige:hot-topics:" + schoolId;
        try {
            List<String> cached = redisTemplate.opsForList().range(cacheKey, 0, limit - 1);
            if (cached != null && !cached.isEmpty()) {
                return cached.stream().map(Object::toString).collect(Collectors.toList());
            }
        } catch (Exception e) {
            log.warn("读取热门话题缓存失败: {}", e.getMessage());
        }

        // Bug #91: 改为SQL聚合查询而非内存统计
        // 使用 SUBSTRING_INDEX + GROUP BY 在数据库层聚合标签频次
        // 对于逗号分隔的tags字段，先拆分再聚合
        List<Content> contents = this.list(new LambdaQueryWrapper<Content>()
                .eq(Content::getSchoolId, schoolId)
                .eq(Content::getContentState, 0)
                .isNotNull(Content::getTopicTags)
                .ne(Content::getTopicTags, "")
                .select(Content::getTopicTags));
        
        // 统计各标签出现频次（内存聚合，因MySQL无原生SPLIT函数）
        Map<String, Integer> tagCount = new HashMap<>();
        for (Content c : contents) {
            if (c.getTopicTags() == null) continue;
            for (String t : c.getTopicTags().split(",")) {
                String trimmed = t.trim();
                if (!trimmed.isEmpty()) {
                    tagCount.merge(trimmed, 1, Integer::sum);
                }
            }
        }

        // 按频次排序取Top N
        List<String> hotTags = tagCount.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry::getKey))
                .limit(limit)
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());

        // 写入Redis缓存（1小时过期）
        try {
            if (!hotTags.isEmpty()) {
                redisTemplate.delete(cacheKey);
                redisTemplate.opsForList().rightPushAll(cacheKey, hotTags);
                redisTemplate.expire(cacheKey, Duration.ofHours(1));
            }
        } catch (Exception e) {
            log.warn("写入热门话题缓存失败: {}", e.getMessage());
        }

        return hotTags;
    }

    // ============ 工具方法 ============

/**
 * 获取用户收藏的帖子列表
 * BUG-6 修复: 收藏写入路径是 toggleCollect → Redis feige:collect:content:* → 定时同步 bbs_like_record(recordType=1)。
 * 原实现查询 bbs_admire(isContent=2)，但全代码库无任何路径写入该组合，"我的收藏"恒为空。
 * 改为从同一事实源 bbs_like_record 读取（表含 uk_user_content_type 唯一键与 idx_like_user_content 索引）。
 */
@Override
public Page<Content> getCollectList(String userId, int page, int pageSize) {
    // 先查收藏记录获取用户收藏的 contentId 列表
    Page<LikeRecord> recordPage = likeRecordMapper.selectPage(new Page<>(page, pageSize),
            new LambdaQueryWrapper<LikeRecord>()
                    .eq(LikeRecord::getUserId, userId)
                    .eq(LikeRecord::getRecordType, 1) // 1=收藏
                    .orderByDesc(LikeRecord::getCreateTime));
    if (recordPage.getRecords().isEmpty()) {
        return new Page<>(page, pageSize);
    }
    // 取出 contentId 列表，批量查询帖子
    java.util.List<String> contentIds = recordPage.getRecords().stream()
            .map(LikeRecord::getContentId).toList();
    LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<Content>()
            .in(Content::getContentId, contentIds)
            .eq(Content::getContentState, ContentState.NORMAL.getCode());
    java.util.List<Content> contents = this.list(wrapper);
    // 按 recordPage 顺序排序
    java.util.Map<String, Content> contentMap = contents.stream()
            .collect(java.util.stream.Collectors.toMap(Content::getContentId, c -> c, (a, b) -> a));
    java.util.List<Content> sorted = contentIds.stream()
            .map(contentMap::get)
            .filter(java.util.Objects::nonNull)
            .toList();
    Page<Content> result = new Page<>(page, pageSize, recordPage.getTotal());
    result.setRecords(sorted);
    return result;
}

/**
 * 获取用户点赞的帖子列表
 * BUG-7 修复: 点赞写入路径是 likeContent → Redis feige:like:content:* + bbs_like_record(recordType=0)。
 * 原实现查询 bbs_admire(isContent=1)，与写入路径互不相通（双存储脑裂），"我的点赞"恒为空。
 * 改为从同一事实源 bbs_like_record 读取。
 */
@Override
public Page<Content> getLikeList(String userId, int page, int pageSize) {
    // 先查点赞记录获取用户点赞的 contentId 列表
    Page<LikeRecord> recordPage = likeRecordMapper.selectPage(new Page<>(page, pageSize),
            new LambdaQueryWrapper<LikeRecord>()
                    .eq(LikeRecord::getUserId, userId)
                    .eq(LikeRecord::getRecordType, 0) // 0=点赞
                    .orderByDesc(LikeRecord::getCreateTime));
    if (recordPage.getRecords().isEmpty()) {
        return new Page<>(page, pageSize);
    }
    // 取出 contentId 列表，批量查询帖子
    java.util.List<String> contentIds = recordPage.getRecords().stream()
            .map(LikeRecord::getContentId).toList();
    LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<Content>()
            .in(Content::getContentId, contentIds)
            .eq(Content::getContentState, ContentState.NORMAL.getCode());
    java.util.List<Content> contents = this.list(wrapper);
    // 按 recordPage 顺序排序
    java.util.Map<String, Content> contentMap = contents.stream()
            .collect(java.util.stream.Collectors.toMap(Content::getContentId, c -> c, (a, b) -> a));
    java.util.List<Content> sorted = contentIds.stream()
            .map(contentMap::get)
            .filter(java.util.Objects::nonNull)
            .toList();
    Page<Content> result = new Page<>(page, pageSize, recordPage.getTotal());
    result.setRecords(sorted);
    return result;
}

/**
 * BUG-3/BUG-4: 按候选列表的 contentId 批量回查 DB，以 DB 为权威数据源做
 * 可见范围/状态过滤（ES 索引不含 visibleRange，结果内字段判断恒为 false）。
 * 返回可见帖子（DB 权威版本），保持入参顺序。
 */
@Override
public java.util.List<Content> filterVisible(java.util.List<Content> candidates, String viewerUserId) {
    if (candidates == null || candidates.isEmpty()) {
        return java.util.List.of();
    }
    java.util.List<String> ids = candidates.stream()
            .map(Content::getContentId)
            .filter(java.util.Objects::nonNull)
            .toList();
    if (ids.isEmpty()) {
        return java.util.List.of();
    }
    // listByIds 走 selectBatchIds，@TableLogic 自动过滤已删除行
    java.util.Map<String, Content> dbMap = listByIds(ids).stream()
            .collect(java.util.stream.Collectors.toMap(Content::getContentId, c -> c, (a, b) -> a));
    java.util.List<Content> visible = new java.util.ArrayList<>(candidates.size());
    for (Content candidate : candidates) {
        Content db = dbMap.get(candidate.getContentId());
        if (db == null) {
            continue; // 已删除或不存在
        }
        if (db.getContentState() != ContentState.NORMAL.getCode()) {
            continue; // 已下架/折叠/待审等非正常状态不入搜索结果
        }
        // P0-4: 仅自己可见的帖子仅作者本人可见
        if (db.getVisibleRange() != 0
                && (viewerUserId == null || !viewerUserId.equals(db.getUserId()))) {
            continue;
        }
        visible.add(db);
    }
    return visible;
}

    // ============ P1-6: 置顶/加精 ============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void toggleTop(String contentId, boolean isTop) {
        Content content = getById(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.CONTENT_NOT_FOUND);
        }
        update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Content>()
                .eq(Content::getContentId, contentId)
                .set(Content::getIsTop, isTop ? 1 : 0)
                .set(Content::getUpdateTime, LocalDateTime.now()));
        log.info("帖子置顶操作: contentId={}, isTop={}", contentId, isTop);
        // 置顶操作同步 ES 索引
        try {
            messageProducer.sendEsIndexMessage(contentId, "INDEX");
        } catch (Exception e) {
            log.warn("置顶后ES索引同步失败: contentId={}, error={}", contentId, e.getMessage());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void toggleSpecial(String contentId, boolean isSpecial) {
        Content content = getById(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.CONTENT_NOT_FOUND);
        }
        update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Content>()
                .eq(Content::getContentId, contentId)
                .set(Content::getIsSpecial, isSpecial ? 1 : 0)
                .set(Content::getUpdateTime, LocalDateTime.now()));
        log.info("帖子加精操作: contentId={}, isSpecial={}", contentId, isSpecial);
        // 加精操作同步 ES 索引
        try {
            messageProducer.sendEsIndexMessage(contentId, "INDEX");
        } catch (Exception e) {
            log.warn("加精后ES索引同步失败: contentId={}, error={}", contentId, e.getMessage());
        }
    }

    @Override
    public java.util.List<Content> getTopContents(int schoolId, String plateId) {
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<Content>()
                .eq(Content::getContentState, ContentState.NORMAL.getCode())
                .eq(Content::getIsTop, 1);
        if (schoolId > 0) {
            wrapper.eq(Content::getSchoolId, schoolId);
        }
        if (StringUtils.hasText(plateId)) {
            wrapper.eq(Content::getPlateId, plateId);
        }
        wrapper.orderByDesc(Content::getCreateTime);
        return list(wrapper);
    }

    /**
     * P3-20: 标记帖子为已解决/取消标记
     * 仅帖子作者可操作，用于悬赏帖沉淀知识
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void toggleSolved(String contentId, String userId, boolean solved) {
        Content content = getById(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.CONTENT_NOT_FOUND);
        }
        if (!content.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅作者可标记已解决");
        }
        update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Content>()
                .eq(Content::getContentId, contentId)
                .set(Content::getIsSolved, solved ? 1 : 0));
        log.info("帖子已解决标记: contentId={}, solved={}, userId={}", contentId, solved, userId);
        // 同步 ES 索引
        try {
            messageProducer.sendEsIndexMessage(contentId, "INDEX");
        } catch (Exception e) {
            log.warn("已解决标记后ES索引同步失败: contentId={}, error={}", contentId, e.getMessage());
        }
    }

    /**
     * P3-19: 增加转发数
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void incrementForward(String contentId) {
        update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Content>()
                .eq(Content::getContentId, contentId)
                .setSql("forwardNum = forwardNum + 1"));
        log.info("帖子转发数+1: contentId={}", contentId);
    }

    /**
     * P3-20: 查询已解决帖子列表
     */
    @Override
    public Page<Content> getSolvedContents(int page, int pageSize, int schoolId) {
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<Content>()
                .eq(Content::getContentState, ContentState.NORMAL.getCode())
                .eq(Content::getIsSolved, 1);
        if (schoolId > 0) {
            wrapper.eq(Content::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(Content::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    /**
     * P3-21: 获取话题详情
     */
    @Override
    public java.util.Map<String, Object> getTopicDetail(String tag, int schoolId) {
        // 统计该话题下的帖子数
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<Content>()
                .eq(Content::getContentState, ContentState.NORMAL.getCode());
        // BUG-18 修复: 与 searchByTopicTag 一致，按逗号分隔标签整体匹配，避免 LIKE 子串误命中
        if (StringUtils.hasText(tag)) {
            wrapper.apply("CONCAT(',', REPLACE(topicTags, ' ', ''), ',') LIKE CONCAT('%,', {0}, ',%')", tag.trim());
        }
        if (schoolId > 0) {
            wrapper.eq(Content::getSchoolId, schoolId);
        }
        long count = count(wrapper);

        // 获取该话题下最新的几条帖子
        wrapper.orderByDesc(Content::getCreateTime).last("LIMIT 5");
        java.util.List<Content> recentPosts = list(wrapper);

        java.util.Map<String, Object> result = new java.util.HashMap<>();
        result.put("tag", tag);
        result.put("postCount", count);
        result.put("recentPosts", recentPosts);
        result.put("description", "#" + tag);
        return result;
    }

    private String cleanXss(String html) {
        if (!StringUtils.hasText(html)) return html;
        return org.jsoup.Jsoup.clean(html, org.jsoup.safety.Safelist.relaxed());
    }

    /**
     * Bug #138/#139: 清除帖子Redis缓存
     * 在帖子删除/状态变更时调用，防止缓存与DB不一致
     */
    private void clearContentCache(String contentId) {
        try {
            redisTemplate.delete("content:detail:base:" + contentId);
            redisTemplate.delete("content:detail:full:" + contentId);
        } catch (Exception e) {
            log.warn("清除帖子缓存失败: contentId={}, error={}", contentId, e.getMessage());
        }
    }
}
