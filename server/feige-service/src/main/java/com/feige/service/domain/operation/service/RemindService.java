package com.feige.service.domain.operation.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.operation.entity.Remind;

/**
 * 通知/提醒服务接口
 */
public interface RemindService extends IService<Remind> {

    /** 创建通知 */
    void createRemind(Remind remind);

    /** 分页查询通知列表 */
    Page<Remind> pageReminds(int page, int pageSize, String userId);

    /** 标记通知为已读 */
    void markAsRead(String remindId, String userId);

    /** 获取未读通知数量 */
    int getUnreadCount(String userId);
}
