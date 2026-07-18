package com.feige.service.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.entity.BlockRecord;

public interface BlockRecordService extends IService<BlockRecord> {
    boolean toggleBlock(String userId, String targetId);
    boolean isBlocked(String userId, String targetId);
}
