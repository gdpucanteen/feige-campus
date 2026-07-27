package com.feige.service.domain.course.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.course.entity.CourseTable;

import java.util.List;

public interface CourseTableService extends IService<CourseTable> {
    List<CourseTable> getCoursesByUserId(String userId, int schoolId);
    CourseTable addCourse(CourseTable course);
    boolean deleteCourse(String courseId, String userId);
}
