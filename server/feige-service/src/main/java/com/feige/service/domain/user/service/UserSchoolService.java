package com.feige.service.domain.user.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.user.entity.UserSchool;

/**
 * 校友认证服务接口
 * state: 0=待审核 1=已通过 2=已拒绝
 */
public interface UserSchoolService extends IService<UserSchool> {

    /** 提交校友认证申请 */
    UserSchool submitVerification(String userId, Integer schoolId, String stuNum,
                                   String realName, String idCardUrl);

    /** 获取当前用户的认证状态 */
    UserSchool getMyVerification(String userId);

    /** 审核校友认证（管理员） */
    void reviewVerification(String id, boolean approved, String rejectReason);

    /** 分页查询认证申请列表（管理员） */
    Page<UserSchool> pageVerifications(int page, int pageSize, Integer schoolId, Integer state);

    /**
     * V2复审修复(V2-2): 管理端认证审核专用分页查询 — 解密 realName/idCardUrl 供管理员核对
     * （pageVerifications 为用户侧口径：姓名脱敏、证件照置空，管理端审核无法使用）。
     * 仅限 ADMIN 角色路径调用。
     */
    Page<UserSchool> pageVerificationsForAdmin(int page, int pageSize, Integer schoolId, Integer state);

    /**
     * V2复审修复(V2-2): 管理端认证审核详情 — 解密 realName/idCardUrl 后返回
     * （getById 直取实体返回的是加密密文，管理端无法审核）。
     * 仅限 ADMIN 角色路径调用。
     */
    UserSchool getVerificationDetailForAdmin(String id);

    /** 检查用户是否已通过校友认证 */
    boolean isVerified(String userId);
}
