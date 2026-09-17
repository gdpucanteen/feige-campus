package com.feige.service.domain.social.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.social.entity.ActivityOwner;

/**
 * 活动主办方服务接口
 * ownerType: 1=个人 2=社团 3=官方
 * state: 0=待审核 1=已通过 2=已拒绝
 */
public interface ActivityOwnerService extends IService<ActivityOwner> {

    /** 申请成为主办方 */
    ActivityOwner applyOwner(String userId, String ownerName, int ownerType,
                              String contactInfo, Integer schoolId);

    /** 获取用户的主办方信息 */
    ActivityOwner getMyOwnerInfo(String userId);

    /** 审核主办方申请（管理员） */
    void reviewOwner(String id, boolean approved, String rejectReason);

    /** 分页查询主办方列表 */
    Page<ActivityOwner> pageOwners(int page, int pageSize, Integer schoolId, Integer state);
}
