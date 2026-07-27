package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.social.entity.Party;
import com.feige.service.domain.social.entity.PartyJoin;
import com.feige.service.domain.social.entity.PartyKind;
import com.feige.service.domain.social.mapper.PartyJoinMapper;
import com.feige.service.domain.social.mapper.PartyKindMapper;
import com.feige.service.domain.social.mapper.PartyMapper;
import com.feige.service.domain.social.service.PartyService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 组局服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PartyServiceImpl extends ServiceImpl<PartyMapper, Party> implements PartyService {

    private final StringRedisTemplate redisTemplate;
    private final PartyKindMapper partyKindMapper;
    private final PartyJoinMapper partyJoinMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void createParty(Party party) {
        if (!StringUtils.hasText(party.getTitle())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "活动标题不能为空");
        }
        // 修复 Bug-C5: 统一由Service管理状态，Controller不再设置status
        party.setNumJoin(0);
        party.setStatus(1); // 1=正常
        party.setCreateTime(LocalDateTime.now());
        party.setUpdateTime(LocalDateTime.now());
        save(party);
        log.info("组局创建成功: id={}, title={}", party.getId(), party.getTitle());
    }

    @Override
    public void pageParties(Page<Party> page, Integer schoolId) {
        LambdaQueryWrapper<Party> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(Party::getSchoolId, schoolId);
        }
        wrapper.eq(Party::getStatus, 1)
               .orderByDesc(Party::getCreateTime);
        this.page(page, wrapper);
    }

    @Override
    public void getPartyDetail(String id) {
        // Implemented by getById in controller directly
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void joinParty(String partyId, String userId) {
        // 修复 Bug-H4: 加入前检查 Party 存在性、状态、容量
        Party party = getById(partyId);
        if (party == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "组局不存在");
        }
        if (party.getStatus() == null || party.getStatus() != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该组局已关闭或已结束");
        }
        int maxNum = party.getNum() != null ? party.getNum() : 0;
        int currentJoin = party.getNumJoin() != null ? party.getNumJoin() : 0;
        if (maxNum > 0 && currentJoin >= maxNum) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该组局人数已满");
        }

        // 写入DB参与记录 — DB唯一约束(party_id, user_id)防止并发重复加入
        LambdaQueryWrapper<PartyJoin> checkWrapper = new LambdaQueryWrapper<>();
        checkWrapper.eq(PartyJoin::getPartyId, partyId)
                     .eq(PartyJoin::getUserId, userId);
        PartyJoin existing = partyJoinMapper.selectOne(checkWrapper);
        if (existing != null) {
            if (existing.getState() != null && existing.getState() == 0) {
                // 之前被踢出，重新加入
                existing.setState(1);
                existing.setJoinTime(LocalDateTime.now());
                partyJoinMapper.updateById(existing);
            } else {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已加入该活动");
            }
        } else {
            PartyJoin join = new PartyJoin();
            join.setPartyId(partyId);
            join.setUserId(userId);
            join.setState(1);
            join.setJoinTime(LocalDateTime.now());
            try {
                partyJoinMapper.insert(join);
            } catch (org.springframework.dao.DuplicateKeyException e) {
                // 并发插入，唯一约束兜底
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已加入该活动");
            }
        }

        // BUG修复: 使用原子CAS更新人数，配合 ge 条件防止超额加入
        if (maxNum > 0) {
            int affected = baseMapper.update(null,
                    new LambdaUpdateWrapper<Party>()
                            .eq(Party::getId, partyId)
                            .lt(Party::getNumJoin, maxNum)
                            .setSql("num_join = num_join + 1")
                            .set(Party::getUpdateTime, LocalDateTime.now()));
            if (affected == 0) {
                // 并发导致名额已满，回滚
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该组局人数已满");
            }
        } else {
            // 无人数限制，直接原子+1
            baseMapper.update(null,
                    new LambdaUpdateWrapper<Party>()
                            .eq(Party::getId, partyId)
                            .setSql("num_join = num_join + 1")
                            .set(Party::getUpdateTime, LocalDateTime.now()));
        }

        // Bug#96修复: Redis操作移至DB操作之后，确保DB成功后再写Redis（事务提交后Redis才生效）
        String joinKey = "feige:party:join:" + partyId;
        redisTemplate.opsForSet().add(joinKey, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void leaveParty(String partyId, String userId) {
        LambdaQueryWrapper<PartyJoin> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(PartyJoin::getPartyId, partyId)
               .eq(PartyJoin::getUserId, userId);
        int deleted = partyJoinMapper.delete(wrapper);

        // Bug#97修复: 只有实际删除了记录才递减num_join，防止未加入的用户调用导致计数错误
        if (deleted > 0) {
            Party party = getById(partyId);
            if (party != null) {
                // 修复Bug#52: 使用原子CAS更新numJoin，防止并发覆盖
                baseMapper.update(null,
                        new LambdaUpdateWrapper<Party>()
                                .eq(Party::getId, partyId)
                                .setSql("num_join = GREATEST(0, num_join - 1)")
                                .set(Party::getUpdateTime, LocalDateTime.now()));
            }
            // Bug#96修复: Redis操作移至DB之后
            String joinKey = "feige:party:join:" + partyId;
            redisTemplate.opsForSet().remove(joinKey, userId);
        }
    }

    @Override
    public List<PartyKind> getKindList(Integer schoolId) {
        LambdaQueryWrapper<PartyKind> wrapper = new LambdaQueryWrapper<>();
        wrapper.orderByAsc(PartyKind::getSortOrder);
        return partyKindMapper.selectList(wrapper);
    }

    @Override
    public List<PartyJoin> getJoinList(String partyId) {
        LambdaQueryWrapper<PartyJoin> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(PartyJoin::getPartyId, partyId)
               .orderByDesc(PartyJoin::getJoinTime);
        return partyJoinMapper.selectList(wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateJoinState(String partyId, String userId, int state, String operatorId) {
        // 修复 Bug-C5/H2/H3: 验证操作者是组局创建者
        Party party = getById(partyId);
        if (party == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "组局不存在");
        }
        if (!java.util.Objects.equals(party.getUserId(), operatorId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权管理此组局的参与人员");
        }

        LambdaUpdateWrapper<PartyJoin> wrapper = new LambdaUpdateWrapper<>();
        wrapper.eq(PartyJoin::getPartyId, partyId)
               .eq(PartyJoin::getUserId, userId)
               .set(PartyJoin::getState, state);
        int rows = partyJoinMapper.update(null, wrapper);
        if (rows == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "参加记录不存在");
        }

        // 如果是踢出(state=0)，同时从Redis移除
        if (state == 0) {
            String joinKey = "feige:party:join:" + partyId;
            redisTemplate.opsForSet().remove(joinKey, userId);

            // 修复Bug#53: 使用原子CAS更新numJoin，防止并发覆盖
            baseMapper.update(null,
                    new LambdaUpdateWrapper<Party>()
                            .eq(Party::getId, partyId)
                            .setSql("num_join = GREATEST(0, num_join - 1)")
                            .set(Party::getUpdateTime, LocalDateTime.now()));
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updatePartyStatus(String partyId, int status, String operatorId) {
        Party party = getById(partyId);
        if (party == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "组局不存在");
        }
        // 修复 Bug-C5/H5: 验证操作者是组局创建者
        if (!java.util.Objects.equals(party.getUserId(), operatorId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权修改此组局状态");
        }
        // 验证状态合法性
        if (status != 0 && status != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "无效的组局状态");
        }
        // 修复Bug#54: 使用CAS原子UPDATE防止并发状态覆盖
        int affected = baseMapper.update(null,
                new LambdaUpdateWrapper<Party>()
                        .eq(Party::getId, partyId)
                        .eq(Party::getStatus, party.getStatus())
                        .set(Party::getStatus, status)
                        .set(Party::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "组局状态已变更，请刷新后重试");
        }
    }

    @Override
    public Page<Party> myJoins(String userId, int page, int pageSize) {
        // 先查PartyJoin表找到用户加入的partyId列表
        LambdaQueryWrapper<PartyJoin> joinWrapper = new LambdaQueryWrapper<>();
        joinWrapper.eq(PartyJoin::getUserId, userId)
                   .ne(PartyJoin::getState, 0) // 排除被踢出的
                   .orderByDesc(PartyJoin::getJoinTime);
        List<PartyJoin> joins = partyJoinMapper.selectList(joinWrapper);
        if (joins.isEmpty()) {
            return new Page<>(page, pageSize, 0);
        }
        List<String> partyIds = joins.stream()
                .map(PartyJoin::getPartyId)
                .collect(Collectors.toList());

        Page<Party> result = new Page<>(page, pageSize);
        LambdaQueryWrapper<Party> wrapper = new LambdaQueryWrapper<>();
        wrapper.in(Party::getId, partyIds)
               .orderByDesc(Party::getCreateTime);
        return this.page(result, wrapper);
    }

    @Override
    public Page<Party> myPosts(String userId, int page, int pageSize) {
        Page<Party> result = new Page<>(page, pageSize);
        LambdaQueryWrapper<Party> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Party::getUserId, userId)
               .orderByDesc(Party::getCreateTime);
        return this.page(result, wrapper);
    }

    @Override
    public Page<Party> search(String keyword, Integer kindId, Integer schoolId, int page, int pageSize) {
        Page<Party> result = new Page<>(page, pageSize);
        LambdaQueryWrapper<Party> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Party::getStatus, 1);
        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like(Party::getTitle, keyword)
                              .or()
                              .like(Party::getDetail, keyword));
        }
        if (kindId != null && kindId > 0) {
            wrapper.eq(Party::getKindId, kindId);
        }
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(Party::getSchoolId, schoolId);
        }
        wrapper.orderByDesc(Party::getCreateTime);
        return this.page(result, wrapper);
    }

    @Override
    public int totalPeople(Integer schoolId) {
        // P10修复: 使用SQL SUM聚合替代全表加载求和
        QueryWrapper<Party> wrapper = new QueryWrapper<>();
        wrapper.select("COALESCE(SUM(num_join), 0) AS total")
               .eq("status", 1);
        if (schoolId != null && schoolId > 0) {
            wrapper.eq("school_id", schoolId);
        }
        List<Map<String, Object>> result = baseMapper.selectMaps(wrapper);
        if (result != null && !result.isEmpty() && result.get(0).get("total") != null) {
            return ((Number) result.get(0).get("total")).intValue();
        }
        return 0;
    }

    /** 统计活跃参与人数 (state != 0) */
    private long countActiveJoins(String partyId) {
        LambdaQueryWrapper<PartyJoin> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(PartyJoin::getPartyId, partyId)
               .ne(PartyJoin::getState, 0);
        return partyJoinMapper.selectCount(wrapper);
    }
}
