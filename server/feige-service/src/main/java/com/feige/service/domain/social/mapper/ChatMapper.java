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
     * 使用子查询获取每个chaterId的最大id，再JOIN回主表获取完整消息
     */
    @Select("SELECT c.* FROM bbs_chat c " +
            "INNER JOIN (SELECT MAX(id) AS max_id FROM bbs_chat WHERE userId = #{userId} GROUP BY chaterId) m " +
            "ON c.id = m.max_id " +
            "ORDER BY c.createTime DESC")
    IPage<Chat> selectChatListPage(IPage<Chat> page, @Param("userId") String userId);
}
