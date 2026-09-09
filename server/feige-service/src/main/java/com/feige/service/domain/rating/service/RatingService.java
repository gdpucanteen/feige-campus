package com.feige.service.domain.rating.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.rating.entity.RatingCategory;
import com.feige.service.domain.rating.entity.RatingObject;
import com.feige.service.domain.social.entity.UserRating;

import java.util.List;

/**
 * 评分系统Service接口
 */
public interface RatingService extends IService<RatingCategory> {

    // ========== 分类管理 ==========

    /**
     * 获取分类列表
     */
    List<RatingCategory> getCategoryList(Integer schoolId);

    /**
     * 创建分类
     */
    RatingCategory createCategory(RatingCategory category, String userId);

    /**
     * 删除分类（仅创建者或管理员）
     */
    void deleteCategory(Long categoryId, String userId, boolean isAdmin);

    // ========== 评分对象管理 ==========

    /**
     * 获取评分对象列表
     */
    List<RatingObject> getObjectList(Integer schoolId, Long categoryId, String keyword);

    /**
     * FIX-BUG-03修复: 获取评分对象列表（分页）
     */
    Page<RatingObject> getObjectListPage(Integer schoolId, Long categoryId, String keyword, int page, int pageSize);

    /**
     * 获取评分对象详情（含浏览量+1）
     */
    RatingObject getObjectDetail(Long objectId);

    /**
     * 创建评分对象
     */
    RatingObject createObject(RatingObject obj, String userId);

    // ========== 用户评分 ==========

    /**
     * 用户评分（含幂等校验 + 原子更新平均分）
     */
    UserRating rate(UserRating rating, String userId);

    /**
     * 获取对象的用户评分列表
     */
    List<UserRating> getRatingList(Long objectId);

    /**
     * V3-R2-3: 查询用户对某评分对象的已有评分（未评过返回 null），
     * 供"我的评分"展示与重复评分前置拦截
     */
    UserRating getMyRating(Long objectId, String userId);

    /**
     * Bug #227: 分页获取评分列表
     */
    Page<UserRating> getRatingListPage(Long objectId, int pageNum, int pageSize);

    /**
     * 评分点赞（含幂等校验 + 原子自增）
     */
    void likeRating(Long ratingId, String userId);

    /**
     * 课程评价专属特性: 评分点踩
     */
    void dislikeRating(Long ratingId, String userId);

    /**
     * 课程评价专属特性: 按课程名/老师名搜索
     */
    List<RatingObject> searchByCourseOrTeacher(String keyword, Integer schoolId);

    /**
     * Bug #227: 分页搜索
     */
    Page<RatingObject> searchByCourseOrTeacherPage(String keyword, Integer schoolId, int pageNum, int pageSize);
}
