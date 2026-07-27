package com.feige.service.domain.user.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.user.entity.Focus;
import com.feige.service.domain.user.entity.User;

/**
 * 关注关系服务接口
 */
public interface FocusService extends IService<Focus> {

    /** 关注用户 */
    void follow(String uid, String tid);

    /** 取消关注 */
    void unfollow(String uid, String tid);

    /** 检查是否已关注 */
    boolean isFollowing(String uid, String tid);

    /** 获取关注列表 */
    Page<User> getFollowingList(String uid, int page, int pageSize);

    /** 获取粉丝列表 */
    Page<User> getFollowerList(String tid, int page, int pageSize);

    /** 获取关注数 */
    long getFollowingCount(String uid);

    /** 获取粉丝数 */
    long getFollowerCount(String tid);
}
