package com.feige.service.domain.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.feige.service.domain.trade.entity.SecondhandViewHistory;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

@Mapper
public interface SecondhandViewHistoryMapper extends BaseMapper<SecondhandViewHistory> {

    /**
     * 原子 UPSERT: 同一 (user_id, item_id) 重复浏览仅刷新 view_time（保留最近浏览时间）。
     * 依赖 V34 唯一键 uk_secondhand_view_user_item，避免"先查后插"的并发竞态。
     */
    @Insert("INSERT INTO bbs_secondhand_view_history (id, user_id, item_id, view_time) "
            + "VALUES (#{id}, #{userId}, #{itemId}, #{viewTime}) "
            + "ON DUPLICATE KEY UPDATE view_time = VALUES(view_time)")
    int upsert(@Param("id") String id,
               @Param("userId") String userId,
               @Param("itemId") String itemId,
               @Param("viewTime") LocalDateTime viewTime);
}
