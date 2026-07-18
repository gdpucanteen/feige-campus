package com.feige.service.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.entity.CheckRecord;

public interface CheckRecordService extends IService<CheckRecord> {
    CheckRecord checkContent(String contentId, String userId, int schoolId);
}
