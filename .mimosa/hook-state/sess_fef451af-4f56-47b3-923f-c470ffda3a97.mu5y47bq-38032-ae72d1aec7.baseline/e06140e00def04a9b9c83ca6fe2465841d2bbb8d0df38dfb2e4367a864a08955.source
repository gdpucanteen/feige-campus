package com.feige.service.domain.operation.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.operation.entity.Feedback;

public interface FeedbackService {
    Feedback submit(String userId, Integer schoolId, String type, String content, String contact);
    Page<Feedback> listMine(String userId, int page, int pageSize);
    Page<Feedback> listAdmin(Integer schoolId, String status, int page, int pageSize);
    void reply(String id, Integer schoolId, String status, String reply);
    default void reply(String id, Integer schoolId, String status, String reply, String operator) {
        reply(id, schoolId, status, reply);
    }
}
