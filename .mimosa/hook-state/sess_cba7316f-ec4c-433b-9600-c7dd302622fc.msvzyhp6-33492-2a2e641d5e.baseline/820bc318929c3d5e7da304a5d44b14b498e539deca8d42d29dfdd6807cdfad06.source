package com.feige.service.domain.errand.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.errand.entity.ErrandRider;

/**
 * 跑腿骑手Service接口
 */
public interface ErrandRiderService extends IService<ErrandRider> {

    /**
     * 申请成为骑手
     */
    ErrandRider applyRider(ErrandRider rider, String userId);

    /**
     * 审核骑手申请
     */
    void auditRider(String riderId, int auditState, String reason);

    /**
     * 获取骑手信息
     */
    ErrandRider getRiderByUserId(String userId);

    /**
     * 骑手列表（管理端）
     */
    Page<ErrandRider> pageRiders(int page, int pageSize, Integer schoolId, Integer auditState, Integer isBanned);

    /**
     * 封禁/解封骑手
     */
    void toggleBan(String riderId);

    /**
     * 更新骑手评分
     */
    void updateRating(String riderId, double rating);
}
