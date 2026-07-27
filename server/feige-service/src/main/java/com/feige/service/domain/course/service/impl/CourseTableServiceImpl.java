package com.feige.service.domain.course.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.course.entity.CourseTable;
import com.feige.service.domain.course.mapper.CourseTableMapper;
import com.feige.service.domain.course.service.CourseTableService;
import com.feige.common.utils.IdUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Service
public class CourseTableServiceImpl extends ServiceImpl<CourseTableMapper, CourseTable> implements CourseTableService {

    @Override
    public List<CourseTable> getCoursesByUserId(String userId, int schoolId) {
        return list(new LambdaQueryWrapper<CourseTable>()
                .eq(CourseTable::getUserId, userId)
                .eq(CourseTable::getSchoolId, schoolId)
                .orderByAsc(CourseTable::getWeekDay)
                .orderByAsc(CourseTable::getSectionStart));
    }

    @Override
    public CourseTable addCourse(CourseTable course) {
        course.setId(IdUtils.generateId());
        course.setCreateTime(LocalDateTime.now());
        course.setUpdateTime(LocalDateTime.now());
        save(course);
        log.info("课程添加: id={}, userId={}", course.getId(), course.getUserId());
        return course;
    }

    @Override
    public boolean deleteCourse(String courseId, String userId) {
        // 修复: IDOR — 校验课程归属
        CourseTable course = getById(courseId);
        if (course == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "课程不存在");
        }
        if (!java.util.Objects.equals(course.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权删除他人课程");
        }
        return removeById(courseId);
    }
}
