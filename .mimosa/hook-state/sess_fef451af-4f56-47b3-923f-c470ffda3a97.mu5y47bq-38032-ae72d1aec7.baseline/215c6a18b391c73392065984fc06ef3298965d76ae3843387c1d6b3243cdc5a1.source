package com.feige.service.domain.social.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.feige.service.domain.social.entity.Chat;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ChatMapper extends BaseMapper<Chat> {

    /**
     * P11修复: 获取每个会话的最新消息（分页）
     * SVC-029: 增加 schoolId 过滤实现学校隔离
     * BUG-14修复: 原子查询用MAX(id)取最新行，但bbs_chat.id为VARCHAR(32)，存量UUID主键
     * (a-f开头)字典序恒大于纯数字雪花ID，含存量UUID消息的会话永远显示旧消息为"最新消息"。
     * 改用ROW_NUMBER按 createTime DESC(并以id DESC仅作同一时刻的稳定排序)取每个会话最新一行
     */
    @Select("SELECT c.* FROM bbs_chat c " +
            "INNER JOIN (SELECT id, ROW_NUMBER() OVER (PARTITION BY chaterId " +
            "ORDER BY createTime DESC, id DESC) AS rn " +
            "FROM bbs_chat WHERE userId = #{userId} " +
            "AND (#{schoolId} IS NULL OR #{schoolId} = 0 OR schoolId = #{schoolId}) " +
            ") m ON c.id = m.id AND m.rn = 1 " +
            "ORDER BY c.createTime DESC")
    IPage<Chat> selectChatListPage(IPage<Chat> page, @Param("userId") String userId, @Param("schoolId") Long schoolId);
}
