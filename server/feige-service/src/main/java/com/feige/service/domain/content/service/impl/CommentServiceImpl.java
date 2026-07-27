package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.mapper.CommentMapper;
import com.feige.service.domain.content.service.CommentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 评论服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CommentServiceImpl extends ServiceImpl<CommentMapper, Comment> implements CommentService {

    private final StringRedisTemplate redisTemplate;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Comment publishComment(Comment comment) {
        if (!StringUtils.hasText(comment.getContentId())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "帖子ID不能为空");
        }
        if (!StringUtils.hasText(comment.getUserId())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "用户ID不能为空");
        }

        // XSS过滤
        if (StringUtils.hasText(comment.getCommentText())) {
            comment.setCommentText(
                org.jsoup.Jsoup.clean(comment.getCommentText(), org.jsoup.safety.Safelist.relaxed())
            );
        }

        comment.setCommentId(IdUtils.generateId());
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
        return comment;
    }

    @Override
    public Page<Comment> pageMainComments(int pageNum, int pageSize, String contentId) {
        LambdaQueryWrapper<Comment> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Comment::getContentId, contentId)
               .eq(Comment::getIsMain, 1)
               .eq(Comment::getCommentState, 0)
               .orderByDesc(Comment::getCreateTime);
        return page(new Page<>(pageNum, pageSize), wrapper);
    }

    @Override
    public List<Comment> getChildComments(String commentId) {
        LambdaQueryWrapper<Comment> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Comment::getReplyCommentId, commentId)
               .eq(Comment::getCommentState, 0)
               .orderByAsc(Comment::getCreateTime);
        return list(wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class) // 修复Bug#44: Redis+DB操作需要事务保证原子性
    public void likeComment(String commentId, String userId, boolean isLike) {
        Comment comment = getById(commentId);
        if (comment == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "评论不存在");
        }

        // 使用Redis Set防重复点赞
        String likeKey = "feige:comment:like:" + commentId;
        if (isLike) {
            // Bug#25修复: opsForSet().add()返回Long而非Boolean，需正确处理null情况
            Long added = redisTemplate.opsForSet().add(likeKey, userId);
            if (added != null && added > 0) {
                // 修复Bug#46: Redis Set设置TTL防止内存泄漏
                redisTemplate.expire(likeKey, java.time.Duration.ofDays(30));
                // 修复 S10: 使用原子SQL更新点赞数，防止并发Lost Update
                update(new LambdaUpdateWrapper<Comment>()
                        .eq(Comment::getCommentId, commentId)
                        .setSql("up_num = up_num + 1"));
            }
        } else {
            Long removed = redisTemplate.opsForSet().remove(likeKey, userId);
            if (removed != null && removed > 0) {
                // 修复 S10: 使用原子SQL，配合GREATEST防负数
                update(new LambdaUpdateWrapper<Comment>()
                        .eq(Comment::getCommentId, commentId)
                        .setSql("up_num = GREATEST(0, up_num - 1)"));
            }
        }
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
        comment.setCommentState(3); // 3=已删除
        comment.setUpdateTime(LocalDateTime.now());
        updateById(comment);
        log.info("评论删除成功: commentId={}, userId={}", commentId, userId);
    }

    @Override
    public void updateChildrenNum(String commentId, int delta) {
        // 修复 S11: 使用原子SQL更新子评论数 — 参数化方式防止SQL注入
        if (delta >= 0) {
            update(new LambdaUpdateWrapper<Comment>()
                    .eq(Comment::getCommentId, commentId)
                    .setSql("children_num = children_num + {0}", delta));
        } else {
            update(new LambdaUpdateWrapper<Comment>()
                    .eq(Comment::getCommentId, commentId)
                    .setSql("children_num = GREATEST(0, children_num + {0})", delta));
        }
    }
}
