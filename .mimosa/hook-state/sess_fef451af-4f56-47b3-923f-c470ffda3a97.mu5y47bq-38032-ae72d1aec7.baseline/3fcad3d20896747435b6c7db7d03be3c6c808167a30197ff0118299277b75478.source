package com.feige.service.domain.course.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.course.entity.CourseTable;
import com.feige.service.domain.course.mapper.CourseTableMapper;
import com.feige.service.domain.course.service.CourseTableService;
import com.feige.common.utils.IdUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Service
public class CourseTableServiceImpl extends ServiceImpl<CourseTableMapper, CourseTable> implements CourseTableService {

    @Override
    public List<CourseTable> getCoursesByUserId(String userId, int schoolId) {
        // T3.3修复: schoolId <= 0 时从当前登录用户获取，保证查询维度与写入维度一致
        if (schoolId <= 0) {
            Long currentSchoolId = SecurityUtils.getCurrentSchoolId();
            if (currentSchoolId != null) {
                schoolId = currentSchoolId.intValue();
            }
        }
        return list(new LambdaQueryWrapper<CourseTable>()
                .eq(CourseTable::getUserId, userId)
                .eq(CourseTable::getSchoolId, schoolId)
                .orderByAsc(CourseTable::getWeekDay)
                .orderByAsc(CourseTable::getSectionStart));
    }

    /**
     * T3.3: 管理端课程列表查询（按学校ID查询，超管可跨校区）
     * 与 C 端同一数据源、同条件，保证数据一致。
     */
    @Override
    public Page<CourseTable> pageCoursesForAdmin(int page, int size, Integer schoolId, String keyword) {
        // R07-BUG-8修复: 分页参数夹紧
        page = Math.max(page, 1);
        if (size > 100) size = 100;
        size = Math.max(size, 1);
        LambdaQueryWrapper<CourseTable> wrapper = new LambdaQueryWrapper<>();
        // 超管可跨校区查询（schoolId 为 null 时不过滤），普通管理员只能查本校区
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(CourseTable::getSchoolId, schoolId);
        } else if (!SecurityUtils.isAdmin()) {
            // 非超管且未指定 schoolId 时，按当前用户所在校区过滤
            Long currentSchoolId = SecurityUtils.getCurrentSchoolId();
            if (currentSchoolId != null) {
                wrapper.eq(CourseTable::getSchoolId, currentSchoolId.intValue());
            }
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.like(CourseTable::getCourseName, keyword);
        }
        wrapper.orderByDesc(CourseTable::getCreateTime);
        return page(new Page<>(page, size), wrapper);
    }

    @Override
    public CourseTable addCourse(CourseTable course) {
        course.setId(IdUtils.generateOrderedId());
        // T3.2修复: 手动添加课程时补 school_id 赋值（取当前登录用户所属校区）
        if (course.getSchoolId() == null || course.getSchoolId() <= 0) {
            Long currentSchoolId = SecurityUtils.getCurrentSchoolId();
            if (currentSchoolId != null) {
                course.setSchoolId(currentSchoolId.intValue());
            } else {
                course.setSchoolId(0);
            }
        }
        course.setCreateTime(LocalDateTime.now());
        course.setUpdateTime(LocalDateTime.now());
        save(course);
        log.info("课程添加: id={}, userId={}, schoolId={}", course.getId(), course.getUserId(), course.getSchoolId());
        return course;
    }

    @Override
    public CourseTable updateCourse(String courseId, String userId, CourseTable updates) {
        // P1-7: 归属校验与 deleteCourse 同口径（IDOR 防护）
        CourseTable course = getById(courseId);
        if (course == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "课程不存在");
        }
        if (!java.util.Objects.equals(course.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权修改他人课程");
        }
        // 仅白名单业务字段可变更（userId/schoolId/createTime 不在可编辑范围）
        course.setCourseName(updates.getCourseName());
        course.setCourseCode(updates.getCourseCode());
        course.setTeacherName(updates.getTeacherName());
        course.setCredits(updates.getCredits());
        course.setCourseType(updates.getCourseType());
        course.setCourseColor(updates.getCourseColor());
        course.setRemark(updates.getRemark());
        course.setWeekDay(updates.getWeekDay());
        course.setSectionStart(updates.getSectionStart());
        course.setSectionEnd(updates.getSectionEnd());
        course.setStartWeek(updates.getStartWeek());
        course.setEndWeek(updates.getEndWeek());
        course.setLocation(updates.getLocation());
        course.setUpdateTime(LocalDateTime.now());
        // V7-R1-8 并发守卫: updateById（逻辑删除过滤后 WHERE id=? AND deleted=0）影响 0 行
        // 说明期间课程已被并发删除/变更，不得照旧返回成功——重查区分语义
        if (!updateById(course)) {
            if (getById(courseId) == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "课程不存在或已被删除");
            }
            // 仍可见但更新未生效（极端竞态）: 提示调用方重试，避免假成功
            throw new BusinessException(ErrorCode.CONFLICT, "课程状态已变化，请重试");
        }
        log.info("课程更新: id={}, userId={}, schoolId={}", courseId, userId, course.getSchoolId());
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
