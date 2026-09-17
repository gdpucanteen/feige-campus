package com.feige.service.domain.course.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.course.entity.CourseTable;

import java.util.List;

public interface CourseTableService extends IService<CourseTable> {
    List<CourseTable> getCoursesByUserId(String userId, int schoolId);

    /**
     * T3.3: 管理端课程列表查询（按学校ID查询，超管可跨校区）
     */
    Page<CourseTable> pageCoursesForAdmin(int page, int size, Integer schoolId, String keyword);

    CourseTable addCourse(CourseTable course);

    /**
     * P1-7: 编辑本人课程（仅归属人可改；可编辑字段白名单见 Controller 层 DTO）
     *
     * @param courseId 课程 ID
     * @param userId   当前登录用户（来自 JWT，服务端注入）
     * @param updates  待更新字段（仅业务字段，userId/schoolId 不在此变更）
     * @return 更新后的课程
     */
    CourseTable updateCourse(String courseId, String userId, CourseTable updates);

    boolean deleteCourse(String courseId, String userId);
}
