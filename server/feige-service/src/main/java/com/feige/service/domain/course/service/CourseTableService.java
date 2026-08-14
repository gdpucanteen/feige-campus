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
    boolean deleteCourse(String courseId, String userId);
}
