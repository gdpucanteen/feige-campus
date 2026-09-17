package com.feige.service.domain.content.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.content.entity.Admire;

/**
 * 点赞/点踩服务接口
 */
public interface AdmireService extends IService<Admire> {

    /** 点赞/取消点赞 */
    void toggleLike(String targetId, String userId, int isContent);

    /** 点踩/取消点踩 */
    void toggleDislike(String targetId, String userId, int isContent);

    /** 检查是否已点赞 */
    boolean isLiked(String targetId, String userId, int isContent);
}
