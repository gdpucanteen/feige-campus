package com.feige.service.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.feige.service.entity.Party;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface PartyMapper extends BaseMapper<Party> {
}