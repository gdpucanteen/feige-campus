package com.feige.service.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.entity.CourseTable;

import java.util.List;

public interface CourseTableService extends IService<CourseTable> {
    List<CourseTable> getCoursesByUserId(String userId, int schoolId);
    CourseTable addCourse(CourseTable course);
    boolean deleteCourse(String courseId, String userId);
}
