package com.feige.service.domain.content.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.content.entity.Comment;

import java.util.List;

public interface CommentService extends IService<Comment> {

    /**
     * 发布评论
     */
    Comment publishComment(Comment comment);

    /**
     * 获取帖子的主评论列表（分页）
     */
    Page<Comment> pageMainComments(int pageNum, int pageSize, String contentId);

    /** AE2: 分页查询主评论 — 支持排序方式 (new/hot) */
    Page<Comment> pageMainComments(int pageNum, int pageSize, String contentId, String sort);

    /** 按查看者回填评论点赞状态；userId 为空时不回填。 */
    default Page<Comment> pageMainComments(int pageNum, int pageSize, String contentId,
                                           String sort, String userId) {
        return pageMainComments(pageNum, pageSize, contentId, sort);
    }

    /**
     * 获取子评论列表
     */
    List<Comment> getChildComments(String commentId);

    /**
     * 点赞/取消点赞评论
     */
    void likeComment(String commentId, String userId, boolean isLike);

    /**
     * 删除评论（仅发布者或管理员）
     */
    void deleteComment(String commentId, String userId);

    /**
     * 更新评论的子评论数
     */
    void updateChildrenNum(String commentId, int delta);
}
