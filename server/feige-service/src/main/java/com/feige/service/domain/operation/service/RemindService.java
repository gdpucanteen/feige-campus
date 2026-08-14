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

    /** 全部标记已读 */
    void markAllAsRead(String userId);

    /** 按类型分页查询通知 */
    Page<Remind> pageRemindsByType(int type, int page, int pageSize, String userId);

    /** 获取未读通知数量 */
    int getUnreadCount(String userId);

    /** AA2: 删除通知（校验归属权） */
    void deleteRemind(String remindId, String userId);

    /** AA2: 批量删除通知 */
    void batchDeleteReminds(java.util.List<String> remindIds, String userId);
}
