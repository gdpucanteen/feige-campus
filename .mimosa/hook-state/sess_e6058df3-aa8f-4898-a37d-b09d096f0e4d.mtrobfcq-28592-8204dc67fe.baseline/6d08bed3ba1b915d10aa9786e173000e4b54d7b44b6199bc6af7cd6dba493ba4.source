package com.feige.service.domain.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.feige.service.domain.user.entity.Vip;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface VipMapper extends BaseMapper<Vip> {

    /**
     * SVC-015修复: CAS 原子插入 VIP 记录 — 仅当用户无生效中的会员时才插入
     * 防止并发请求同时通过"无有效会员"检查导致重复激活
     *
     * @return 影响行数: 1=插入成功(无重复), 0=已有生效会员(拒绝)
     */
    @Insert("INSERT INTO bbs_vip (id, userId, vipType, startTime, expireTime, state, create_time, update_time) " +
            "SELECT #{id}, #{userId}, #{vipType}, #{startTime}, #{expireTime}, 1, #{createTime}, #{updateTime} " +
            "WHERE NOT EXISTS (SELECT 1 FROM bbs_vip WHERE userId = #{userId} AND state = 1)")
    int insertIfNoActiveVip(Vip vip);
}
