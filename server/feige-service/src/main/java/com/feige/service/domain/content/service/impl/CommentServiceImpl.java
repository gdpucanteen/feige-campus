package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.CommentLike;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.CommentLikeMapper;
import com.feige.service.domain.content.mapper.CommentMapper;
import com.feige.service.domain.content.service.CommentService;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserLevelService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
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
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 评论服务实现
 *
 * 工程师A 修复:
 * - BUG-P1-1: 发布评论后同步更新帖子 commentNum
 * - BUG-P1-2: 发布子评论后同步更新主评论 childrenNum
 * - BUG-P1-3: 删除评论后递减帖子 commentNum
 * - BUG-P2-2: 评论点赞改用 Lua 脚本保证原子性
 * - BUG-P2-12: 移除 Service 内部频率限制，统一由 Controller @RateLimit 处理
 * - DIMC-01: 评论点赞事实源由 Redis 迁移到 bbs_comment_like（V52），
 *   Redis feige:comment:like:* 降级为可丢失的加速层（audit A-2/C-1）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CommentServiceImpl extends ServiceImpl<CommentMapper, Comment> implements CommentService {

    private final StringRedisTemplate redisTemplate;
    private final ContentService contentService; // BUG-P1-1: 评论数同步需要操作 Content
    private final MessageProducer messageProducer; // P0-1: 互动通知接线
    private final ContentSecurityService contentSecurityService; // P0-2: 评论机审
    private final UserLevelService userLevelService; // P2-11: 成长值
    private final ScoreRecordService scoreRecordService; // P2-13: 创作激励
    private final UserService userService; // P2-15: @提及用户查询
    private final com.feige.service.config.BusinessMetrics businessMetrics; // P3: 业务指标埋点
    private final CommentLikeMapper commentLikeMapper; // DIMC-01: 评论点赞事实源 (bbs_comment_like)

    // P1-5: 每日任务进度埋点 — 可缺省依赖（埋点为非关键路径，单元测试无需注入）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.social.service.TaskProgressService taskProgressService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Comment publishComment(Comment comment) {
        if (!StringUtils.hasText(comment.getContentId())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "帖子ID不能为空");
        }
        if (!StringUtils.hasText(comment.getUserId())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "用户ID不能为空");
        }

        // BUG-P2-12: 移除 Service 内部频率限制
        // 频率限制统一由 CommentController @RateLimit(key="user", limit=10, window=60) 处理
        // 避免 Controller 和 Service 双重限流导致用户体验不一致

        // P0-4: 帖子存在性 + 评论开关校验（noComment=1 已关闭评论）
        com.feige.service.domain.content.entity.Content post =
                contentService.getById(comment.getContentId());
        if (post == null
                || post.getContentState() != com.feige.common.enums.ContentState.NORMAL.getCode()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在或已被删除");
        }
        if (post.getNoComment() == 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该帖子已关闭评论");
        }

        // Bug #143: XSS白名单收紧 — relaxed 允许过多标签(class/id/style等)，改用 basic 只允许基本格式标签
        if (StringUtils.hasText(comment.getCommentText())) {
            comment.setCommentText(
                org.jsoup.Jsoup.clean(comment.getCommentText(), org.jsoup.safety.Safelist.basic())
            );
        }

        // P0-2: 评论文本同步审核（Fail-Closed）
        if (StringUtils.hasText(comment.getCommentText())) {
            if (!contentSecurityService.checkText(comment.getCommentText(), comment.getUserId())) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "评论内容包含违规信息，请修改后重新发布");
            }
        }

        comment.setCommentId(IdUtils.generateOrderedId());
        comment.setCommentState(0);
        comment.setUpNum(0);
        comment.setDownNum(0);
        comment.setInformNum(0);
        comment.setChildrenNum(0);
        comment.setCreateTime(LocalDateTime.now());
        comment.setUpdateTime(LocalDateTime.now());

        save(comment);
        log.info("评论发布成功: commentId={}, contentId={}, userId={}",
                comment.getCommentId(), comment.getContentId(), comment.getUserId());

        // P1-5: 每日任务埋点 — 评论任务
        if (taskProgressService != null) {
            taskProgressService.track(comment.getUserId(), com.feige.service.domain.social.service.TaskProgressService.TASK_COMMENT);
        }

        // P3: 业务指标 — 评论发布计数
        businessMetrics.incrementCommentPublished();

        // BUG-P1-1: 发布评论后同步更新帖子 commentNum +1
        contentService.update(new LambdaUpdateWrapper<Content>()
                .eq(Content::getContentId, comment.getContentId())
                .setSql("commentNum = commentNum + 1"));

        // BUG-P1-2: 发布子评论时同步更新主评论 childrenNum +1
        if (comment.getIsMain() == 0 && StringUtils.hasText(comment.getReplyCommentId())) {
            updateChildrenNum(comment.getReplyCommentId(), 1);
        }

        // P0-1: 互动通知接线 — 评论后发送通知给帖子作者或被回复者
        try {
            String notifyToUserId = null;
            String notifyTitle = null;
            String notifyContent = null;
            String bizId = comment.getContentId();

            if (comment.getIsMain() == 0 && StringUtils.hasText(comment.getReplyUserId())
                    && !"anonymous".equals(comment.getReplyUserId())) {
                // 子评论：通知被回复者（P2-2: 树洞匿名评论回复不通知，anonymous 为掩码值非真实用户）
                notifyToUserId = comment.getReplyUserId();
                notifyTitle = "有人回复了你的评论";
                notifyContent = comment.getCommentText();
            } else {
                // 主评论：通知帖子作者
                Content content = contentService.getContentDetail(comment.getContentId());
                if (content != null && !content.getUserId().equals(comment.getUserId())) {
                    notifyToUserId = content.getUserId();
                    notifyTitle = "你的帖子收到了新评论";
                    notifyContent = comment.getCommentText();
                }
            }

            if (notifyToUserId != null) {
                messageProducer.sendNotification(NotificationMessage.builder()
                        .type(NotificationMessage.NotificationType.COMMENT)
                        .toUserId(notifyToUserId)
                        .fromUserId(comment.getUserId())
                        .title(notifyTitle)
                        .content(notifyContent != null && notifyContent.length() > 200 ? notifyContent.substring(0, 200) : notifyContent)
                        .bizId(bizId)
                        .build());
            }
        } catch (Exception e) {
            log.warn("评论通知发送失败: commentId={}, error={}", comment.getCommentId(), e.getMessage());
        }

        // P2-11/P2-13: 评论后增加成长值(评论+2)和积分(actionType=2 → 5分)
        try {
            userLevelService.addGrowth(comment.getUserId(), 2, "comment", 1);
            scoreRecordService.addScore(comment.getUserId(), 2, comment.getCommentId(), 5);
        } catch (Exception e) {
            log.warn("评论成长值/积分发放失败: commentId={}, error={}", comment.getCommentId(), e.getMessage());
        }

        // P2-15: @提及解析与通知联动
        try {
            parseMentionsAndNotify(comment.getCommentText(), comment.getUserId(), comment.getContentId());
        } catch (Exception e) {
            log.warn("@提及解析失败: commentId={}, error={}", comment.getCommentId(), e.getMessage());
        }

        return comment;
    }

    @Override
    public Page<Comment> pageMainComments(int pageNum, int pageSize, String contentId) {
        return pageMainComments(pageNum, pageSize, contentId, "new");
    }

    /**
     * AE2: 分页查询主评论 — 支持排序方式
     * @param sort "new"=按时间降序, "hot"=按点赞数降序+时间次序
     */
    @Override
    public Page<Comment> pageMainComments(int pageNum, int pageSize, String contentId, String sort) {
        return pageMainComments(pageNum, pageSize, contentId, sort, null);
    }

    @Override
    public Page<Comment> pageMainComments(int pageNum, int pageSize, String contentId, String sort, String userId) {
        // DIMC-02: 帖子已删除/已下架时评论区整体不可见（孤儿评论治理）— 前置校验帖子状态，
        // 非正常状态直接返回空页，不触碰评论表/计数缓存
        if (!isContentVisible(contentId)) {
            log.info("帖子不存在或已删除/下架，评论分页返回空: contentId={}", contentId);
            return new Page<>(pageNum, pageSize, 0);
        }
        LambdaQueryWrapper<Comment> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Comment::getContentId, contentId)
               .eq(Comment::getIsMain, 1)
               .eq(Comment::getCommentState, 0);
        // AE2: 热评排序 — 点赞数降序 + 时间降序
        if ("hot".equals(sort)) {
            wrapper.orderByDesc(Comment::getUpNum)
                   .orderByDesc(Comment::getCreateTime);
        } else {
            wrapper.orderByDesc(Comment::getCreateTime);
        }
        Page<Comment> result = page(new Page<>(pageNum, pageSize), wrapper);
        if (StringUtils.hasText(userId) && result.getRecords() != null) {
            fillViewerLikedState(result.getRecords(), userId);
        }

        // P2-2: 树洞深化 — 匿名帖（contentType=2）下评论区强制匿名展示
        maskAnonymousIfNeeded(result.getRecords(), contentId);

        // 审计P1修复(楼中楼): 回填 childCount 瞬态字段——前端"查看全部回复"依赖该字段，
        // 楼中楼入口此前永不出现（后端仅有实体层 childrenNum，未对外暴露）
        if (result.getRecords() != null) {
            for (Comment c : result.getRecords()) {
                c.setChildCount(c.getChildrenNum());
            }
        }

        // O2: 缓存评论总数（60秒过期，减少频繁 count 查询）
        try {
            String countKey = "comment:count:" + contentId;
            if (pageNum == 1) {
                redisTemplate.opsForValue().set(countKey, String.valueOf(result.getTotal()),
                    java.time.Duration.ofSeconds(60));
            }
        } catch (Exception e) {
            log.warn("缓存评论总数失败: {}", e.getMessage());
        }

        return result;
    }

    /**
     * DIMC-01: 点赞展示态判定 — Redis 加速层优先，miss 批量回源 bbs_comment_like 并回填缓存。
     * 修复 A-2/C-1 读路径: Redis 键过期/丢失后展示态不再永久失真（原实现只读 Redis）。
     */
    private void fillViewerLikedState(List<Comment> records, String userId) {
        List<String> missIds = new ArrayList<>();
        for (Comment comment : records) {
            try {
                Boolean member = redisTemplate.opsForSet()
                        .isMember("feige:comment:like:" + comment.getCommentId(), userId);
                if (Boolean.TRUE.equals(member)) {
                    comment.setLiked(true);
                } else {
                    missIds.add(comment.getCommentId());
                }
            } catch (Exception e) {
                missIds.add(comment.getCommentId());
                log.debug("读取评论点赞状态失败: commentId={}", comment.getCommentId());
            }
        }
        if (missIds.isEmpty()) {
            return;
        }
        try {
            List<String> likedIds = commentLikeMapper.selectList(
                    new LambdaQueryWrapper<CommentLike>()
                            .eq(CommentLike::getUserId, userId)
                            .in(CommentLike::getCommentId, missIds))
                    .stream()
                    .map(CommentLike::getCommentId)
                    .collect(Collectors.toList());
            // 仅回源 miss 集合：Redis 已命中 liked=true 的记录不被覆盖
            for (Comment comment : records) {
                if (!missIds.contains(comment.getCommentId())) {
                    continue;
                }
                if (likedIds.contains(comment.getCommentId())) {
                    comment.setLiked(true);
                    // 回填加速层（best-effort，键格式与 TTL 不变）
                    try {
                        String likeKey = "feige:comment:like:" + comment.getCommentId();
                        redisTemplate.opsForSet().add(likeKey, userId);
                        redisTemplate.expire(likeKey, Duration.ofDays(30));
                    } catch (Exception e) {
                        log.debug("回填评论点赞缓存失败: commentId={}", comment.getCommentId());
                    }
                } else {
                    comment.setLiked(false);
                }
            }
        } catch (Exception e) {
            log.warn("评论点赞状态回源失败: userId={}, error={}", userId, e.getMessage());
        }
    }

    @Override
    public List<Comment> getChildComments(String commentId) {
        // DIMC-02: 先取主评论定位帖子（匿名掩码本就需要）— 帖子已删除/下架时楼中楼不可见
        Comment parent = getById(commentId);
        if (parent != null && !isContentVisible(parent.getContentId())) {
            return java.util.Collections.emptyList();
        }
        LambdaQueryWrapper<Comment> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Comment::getReplyCommentId, commentId)
               .eq(Comment::getCommentState, 0)
               .orderByAsc(Comment::getCreateTime);
        List<Comment> children = list(wrapper);
        // P2-2: 树洞匿名 — 经主评论回溯帖子，匿名帖下子评论同样掩码
        if (parent != null) {
            maskAnonymousIfNeeded(children, parent.getContentId());
        }
        return children;
    }

    /**
     * DIMC-02: 帖子可见性前置校验（孤儿评论治理）。
     * 不做联表 — 按 contentId 走一次 IN 批量查询取回帖子状态（单 id 亦走 IN，规避 N+1），
     * 仅 contentState=NORMAL 的帖子评论区可见；帖子查无/contentId 为空均视为不可见（fail-closed，
     * 与 publishComment"帖子不存在或已被删除"口径一致）。
     */
    private boolean isContentVisible(String contentId) {
        if (!StringUtils.hasText(contentId)) {
            return false;
        }
        List<Content> posts = contentService.listByIds(java.util.Collections.singletonList(contentId));
        return posts != null && posts.stream().anyMatch(
                post -> post != null
                        && post.getContentState() == com.feige.common.enums.ContentState.NORMAL.getCode());
    }

    /**
     * P2-2: 树洞深化 — 匿名帖（contentType=2）下评论区强制匿名展示
     * 楼中楼里所有人（含楼主回复）均以"anonymous"呈现；真实 userId 仅服务端留存，
     * 通知/点赞归因不受影响。对非匿名帖为空操作。
     */
    private void maskAnonymousIfNeeded(List<Comment> comments, String contentId) {
        if (comments == null || comments.isEmpty() || !StringUtils.hasText(contentId)) {
            return;
        }
        try {
            Content post = contentService.getById(contentId);
            if (post == null || post.getContentType() != 2) {
                return;
            }
            for (Comment c : comments) {
                c.setUserId("anonymous");
                c.setReplyUserId(null);
                c.setReplyNickName(null);
            }
        } catch (Exception e) {
            log.warn("匿名评论掩码失败: contentId={}, err={}", contentId, e.getMessage());
        }
    }

    /**
     * DIMC-01 修复（audit A-2/C-1）: 评论点赞以 DB 表 bbs_comment_like 为事实源，
     * Redis {@code feige:comment:like:{commentId}}（键格式与 30 天 TTL 不变）降级为加速层。
     * <ul>
     *   <li>点赞: INSERT bbs_comment_like，命中 uk(comment_id,user_id) 抛 DuplicateKeyException
     *       → 幂等返回，upNum 不再虚增；</li>
     *   <li>取消: DELETE bbs_comment_like，affected&gt;0 才回减 upNum（GREATEST 防负）；</li>
     *   <li>Redis 仅镜像 DB 结果（可丢失，丢失后由读路径回源重建），不再作为防重判定源。</li>
     * </ul>
     * 与 BUG-P2-2 的差异: 移除 Lua toggle 脚本 — "只看 Redis 判定方向"正是 A-2 的根因，
     * 现方向由请求参数驱动，幂等性由 DB 唯一键/删除行数保证。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void likeComment(String commentId, String userId, boolean isLike) {
        Comment comment = getById(commentId);
        if (comment == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "评论不存在");
        }
        // DIMC-02: 帖子已删除/已下架后评论不可再点赞（先校验再计数，被拒点赞不进指标）
        if (!isContentVisible(comment.getContentId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "帖子已删除或已下架");
        }
        // P3: 业务指标 — 评论点赞计数
        if (isLike) {
            businessMetrics.incrementCommentLiked();
        }

        String likeKey = "feige:comment:like:" + commentId;
        if (isLike) {
            CommentLike like = new CommentLike()
                    .setCommentId(commentId)
                    .setUserId(userId)
                    .setCreateTime(LocalDateTime.now());
            try {
                commentLikeMapper.insert(like);
            } catch (org.springframework.dao.DuplicateKeyException e) {
                // DIMC-01: uk(comment_id,user_id) 幂等兜底 — 并发/重复点赞不重复计数
                log.info("评论点赞幂等命中唯一约束(已点过赞): commentId={}, userId={}", commentId, userId);
                mirrorLikeToRedis(likeKey, userId, true);
                return;
            }
            // 事实行新增成功 → 聚合列 +1
            update(new LambdaUpdateWrapper<Comment>()
                    .eq(Comment::getCommentId, commentId)
                    .setSql("upNum = upNum + 1"));
            mirrorLikeToRedis(likeKey, userId, true);
            registerLikeRedisCompensation(likeKey, userId, true);
            // P0-1: 互动通知接线 — 评论被点赞时通知评论作者
            try {
                if (!comment.getUserId().equals(userId)) {
                    messageProducer.sendNotification(NotificationMessage.builder()
                            .type(NotificationMessage.NotificationType.LIKE)
                            .toUserId(comment.getUserId())
                            .fromUserId(userId)
                            .title("你的评论收到了一个赞")
                            .content(comment.getCommentText() != null && comment.getCommentText().length() > 200 ? comment.getCommentText().substring(0, 200) : comment.getCommentText())
                            // P0-4: relateId 统一存内容ID（与帖子点赞一致），
                            // 客户端"赞通知→帖子详情"直达才可靠；评论ID无详情页可跳
                            .bizId(comment.getContentId())
                            .build());
                }
            } catch (Exception e) {
                log.warn("评论点赞通知发送失败: commentId={}, userId={}, error={}", commentId, userId, e.getMessage());
            }
        } else {
            int deleted = commentLikeMapper.delete(new LambdaQueryWrapper<CommentLike>()
                    .eq(CommentLike::getCommentId, commentId)
                    .eq(CommentLike::getUserId, userId));
            if (deleted > 0) {
                // 事实行删除成功 → 聚合列 -1（GREATEST 防止负数）
                update(new LambdaUpdateWrapper<Comment>()
                        .eq(Comment::getCommentId, commentId)
                        .setSql("upNum = GREATEST(0, upNum - 1)"));
            }
            mirrorLikeToRedis(likeKey, userId, false);
            if (deleted > 0) {
                // 事务回滚会恢复已删行 → 需补偿回缓存，避免"缓存未赞/DB 已赞"漂移
                registerLikeRedisCompensation(likeKey, userId, false);
            }
        }
        // 幂等命中（重复点赞/未点赞取消）: 不更新计数，仅镜像 Redis 纠正展示态
    }

    /** DIMC-01: Redis 加速层镜像（best-effort，失败不阻塞 DB 事实写入） */
    private void mirrorLikeToRedis(String likeKey, String userId, boolean add) {
        try {
            if (add) {
                redisTemplate.opsForSet().add(likeKey, userId);
                redisTemplate.expire(likeKey, Duration.ofDays(30));
            } else {
                redisTemplate.opsForSet().remove(likeKey, userId);
            }
        } catch (Exception e) {
            log.warn("评论点赞 Redis 镜像失败(加速层可丢失): likeKey={}, userId={}, error={}",
                    likeKey, userId, e.getMessage());
        }
    }

    /**
     * DIMC-01: 事务回滚补偿 — 对齐 VoteServiceImpl BUG#153 模式。
     * 仅在"本次调用真实变更了 DB 事实行"后注册：事务回滚时撤销 Redis 镜像，
     * 使缓存回到与回滚后 DB 一致的状态。
     */
    private void registerLikeRedisCompensation(String likeKey, String userId, boolean addedLike) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK) {
                    return;
                }
                try {
                    if (addedLike) {
                        redisTemplate.opsForSet().remove(likeKey, userId);
                    } else {
                        redisTemplate.opsForSet().add(likeKey, userId);
                    }
                    log.info("事务回滚，已补偿评论点赞 Redis 镜像: likeKey={}, userId={}", likeKey, userId);
                } catch (Exception ex) {
                    log.warn("补偿评论点赞 Redis 镜像失败: likeKey={}, userId={}, error={}",
                            likeKey, userId, ex.getMessage());
                }
            }
        });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteComment(String commentId, String userId) {
        Comment comment = getById(commentId);
        if (comment == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "评论不存在");
        }
        if (!java.util.Objects.equals(comment.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权删除他人评论");
        }
        // BUG-11 修复: CAS 更新（仅 commentState=0 可删除）。
        // 原实现无状态前置校验，重复/并发删除都会再次通过校验并重复扣减 commentNum/childrenNum。
        // affected==0 说明已被删除或状态已变更，幂等返回，不重复扣减计数。
        boolean updated = update(new LambdaUpdateWrapper<Comment>()
                .eq(Comment::getCommentId, commentId)
                .eq(Comment::getCommentState, 0) // 仅未删除状态可删除
                .set(Comment::getCommentState, 3)
                .set(Comment::getUpdateTime, LocalDateTime.now()));
        if (!updated) {
            log.info("评论已删除或状态已变更，幂等返回: commentId={}, userId={}", commentId, userId);
            return;
        }
        log.info("评论删除成功: commentId={}, userId={}", commentId, userId);

        // BUG-P1-3: 删除评论后递减帖子 commentNum
        // 使用 GREATEST(0, ...) 防止评论数为负数
        contentService.update(new LambdaUpdateWrapper<Content>()
                .eq(Content::getContentId, comment.getContentId())
                .setSql("commentNum = GREATEST(0, commentNum - 1)"));

        // BUG-P1-2 补充: 删除子评论时递减主评论 childrenNum
        if (comment.getIsMain() == 0 && StringUtils.hasText(comment.getReplyCommentId())) {
            updateChildrenNum(comment.getReplyCommentId(), -1);
        }
    }

    @Override
    public void updateChildrenNum(String commentId, int delta) {
        // 修复 S11: 使用原子SQL更新子评论数 — 参数化方式防止SQL注入
        if (delta >= 0) {
            update(new LambdaUpdateWrapper<Comment>()
                    .eq(Comment::getCommentId, commentId)
                    .setSql("childrenNum = childrenNum + {0}", delta));
        } else {
            update(new LambdaUpdateWrapper<Comment>()
                    .eq(Comment::getCommentId, commentId)
                    .setSql("childrenNum = GREATEST(0, childrenNum + {0})", delta));
        }
    }

    /**
     * P2-15: 解析文本中的 @昵称 提及并发送通知
     * 格式: @昵称 (昵称后以空格/标点/结尾分隔)
     */
    private void parseMentionsAndNotify(String text, String fromUserId, String contentId) {
        if (!StringUtils.hasText(text)) return;

        // 正则匹配 @后面的昵称（2-20个中英文字符）
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("@([\\u4e00-\\u9fa5a-zA-Z0-9_]{2,20})");
        java.util.regex.Matcher matcher = pattern.matcher(text);

        java.util.Set<String> notifiedUsers = new java.util.HashSet<>();
        while (matcher.find()) {
            String nickName = matcher.group(1);
            // 查找用户
            try {
                User mentionedUser = userService.getOne(
                        new LambdaQueryWrapper<User>()
                                .eq(User::getNickName, nickName)
                                .last("LIMIT 1"));
                if (mentionedUser != null && !mentionedUser.getUserId().equals(fromUserId)
                        && !notifiedUsers.contains(mentionedUser.getUserId())) {
                    notifiedUsers.add(mentionedUser.getUserId());
                    // 发送 @提及通知
                    messageProducer.sendNotification(NotificationMessage.builder()
                            .type(NotificationMessage.NotificationType.MENTION)
                            .toUserId(mentionedUser.getUserId())
                            .fromUserId(fromUserId)
                            .title("有人@提到了你")
                            .content(text.length() > 200 ? text.substring(0, 200) : text)
                            .bizId(contentId)
                            .build());
                    log.info("@提及通知已发送: from={}, to={}, nickName={}", fromUserId, mentionedUser.getUserId(), nickName);
                }
            } catch (Exception e) {
                log.warn("@提及用户查询失败: nickName={}, error={}", nickName, e.getMessage());
            }
        }
    }
}
