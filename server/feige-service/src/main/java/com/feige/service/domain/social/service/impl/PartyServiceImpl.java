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
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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
    // BUG-P2-25: 注入UserService用于校验用户性别
    private final UserService userService;

    /**
     * 功能A(组局付费真代收): 付费校验依赖 payment 域 PayRecordService 门面（对齐 SignUpServiceImpl 模式，
     * 不直接依赖 PayRecordMapper 破坏 payment 限界）。
     * 字段注入保持既有测试构造方式兼容（PartyServiceCoverageTest 等按 4 参构造 new 本类）；
     * 单测未注入时对付费组局 fail-closed（拒绝加入），生产环境该 Bean 必然存在。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.payment.service.PayRecordService payRecordService;

    /**
     * P0-3: 通知生产者 — 组局加入/审批/踢出通知。
     * 字段注入保持既有测试构造方式兼容（PartyServiceCoverageTest 按位置参数 new 本类）。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.mq.MessageProducer messageProducer;

    @Override
    public boolean hasJoined(String partyId, String userId) {
        if (!StringUtils.hasText(userId)) {
            return false;
        }
        PartyJoin join = partyJoinMapper.selectOne(new LambdaQueryWrapper<PartyJoin>()
                .eq(PartyJoin::getPartyId, partyId)
                .eq(PartyJoin::getUserId, userId));
        // state: 0=已退出/被踢出，1=已报名，2=已确认 — 非0即视为已加入
        return join != null && join.getState() != null && join.getState() != 0;
    }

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
    public Party getPartyDetail(String id) {
        // SVC-023修复: 实现getPartyDetail方法，不再为空
        Party party = this.getById(id);
        if (party == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "组局不存在");
        }
        return party;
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

        // BUG-P2-25修复: 校验性别限制 — party.sexId: 0=不限, 1=仅限男, 2=仅限女
        // SVC-PARTY-01确认: getPublicUserInfo(userId) 按 userId 参数查询对应用户的性别，非 JWT 用户
        if (party.getSexId() != null && party.getSexId() != 0) {
            User joinUser = userService.getPublicUserInfo(userId);
            if (joinUser != null) {
                int userSex = joinUser.getSex();
                // sexId=1(仅限男)时userSex必须为1(男), sexId=2(仅限女)时userSex必须为2(女)
                if (party.getSexId() == 1 && userSex != 1) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该活动仅限男生参加");
                }
                if (party.getSexId() == 2 && userSex != 2) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该活动仅限女生参加");
                }
            }
        }

        // 写入DB参与记录 — DB唯一约束(party_id, user_id)防止并发重复加入
        // 功能A(组局付费真代收): 在线收费组局（price>0 且 payType 为在线收费）为平台代收每人报名费
        // — 加入前必须存在该用户对该组局的已支付(PAID)记录（PayRecord orderType=PARTY、relatedId=partyId，
        // 对齐 SignUpServiceImpl.hasPaidRecord 的校验写法）。未支付直接拒绝、不占名额；支付成功回调
        // fulfillBusinessOrder 的 PARTY 分支会代为占名额（先支付后占位，与 signUp 支付后报名对称），
        // 本处校验同时兜底"回调延迟/失败后手动重试 join"的补偿路径。payRecordService 未注入(仅手工 new
        // 的单测场景)时 fail-closed，防止校验被绕过。
        // V5-R1-6修复(P2): 强校验仅对"在线收费"组局生效 — 存量 price>0 旧数据（旧文案"AA制"/"到店AA"
        // 等，price 原语义为展示性每人费用）按线下结算处理，不再被静默升级为必须在线支付。
        if (party.isOnlinePaid()) {
            if (payRecordService == null || !payRecordService.hasPaidRecord(userId, "PARTY", partyId)) {
                log.info("付费组局加入被拒绝(无已支付记录): partyId={}, userId={}, price={}",
                        partyId, userId, party.getPrice());
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该组局为付费组局，请先完成支付后再加入");
            }
        }

        LambdaQueryWrapper<PartyJoin> checkWrapper = new LambdaQueryWrapper<>();
        checkWrapper.eq(PartyJoin::getPartyId, partyId)
                     .eq(PartyJoin::getUserId, userId);
        PartyJoin existing = partyJoinMapper.selectOne(checkWrapper);
        if (existing != null) {
            if (existing.getState() != null && existing.getState() == 0) {
                // 之前被踢出，重新加入 — CAS更新防止并发状态覆盖
                int affected = partyJoinMapper.update(null,
                        new LambdaUpdateWrapper<PartyJoin>()
                                .eq(PartyJoin::getId, existing.getId())
                                .eq(PartyJoin::getState, 0)
                                .set(PartyJoin::getState, 1)
                                .set(PartyJoin::getJoinTime, LocalDateTime.now()));
                if (affected == 0) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "加入失败，请刷新后重试");
                }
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

        // ARCH-007修复: Redis操作移到事务提交后执行，避免事务回滚后Redis不一致
        String joinKey = "feige:party:join:" + partyId;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                redisTemplate.opsForSet().add(joinKey, userId);
            }
        });
        // P0-3: 通知组局创建者 — 有新成员加入（自己加入自己的组局不通知）
        if (party.getUserId() != null && !party.getUserId().equals(userId)) {
            sendPartyNotification(party.getUserId(), userId, "组局有新成员加入",
                    "有小伙伴加入了你的组局「" + safePartyTitle(party) + "」，快去看看吧", partyId);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void leaveParty(String partyId, String userId) {
        // Bug #96: leaveParty校验组局状态是否"进行中"
        Party party = getById(partyId);
        if (party == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "组局不存在");
        }
        if (party.getStatus() == null || party.getStatus() == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该组局已关闭，无法退出");
        }
        if (party.getStatus() == 2) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该组局已结束，无法退出");
        }
        // SVC-PARTY-02修复: 改为逻辑删除（state=0），保留记录便于审计和回溯
        LambdaQueryWrapper<PartyJoin> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(PartyJoin::getPartyId, partyId)
                    .eq(PartyJoin::getUserId, userId);
        // 先查询是否存在记录
        PartyJoin existing = partyJoinMapper.selectOne(queryWrapper);
        // BUG-8修复: 仅当记录处于有效状态(state=1)时才允许退出 — 原不检查existing.getState()，
        // 用户被踢出(state=0, num_join已扣)后再调用退出接口会再次扣减num_join，人数失真
        int deleted = 0;
        if (existing != null) {
            deleted = partyJoinMapper.update(null,
                new LambdaUpdateWrapper<PartyJoin>()
                    .eq(PartyJoin::getPartyId, partyId)
                    .eq(PartyJoin::getUserId, userId)
                    .eq(PartyJoin::getState, 1)
                    .set(PartyJoin::getState, 0));
        }

        // Bug#97修复: 只有实际删除了记录才递减num_join，防止未加入的用户调用导致计数错误
        if (deleted > 0) {
            Party partyEntity = getById(partyId);
            if (partyEntity != null) {
                // 修复Bug#52: 使用原子CAS更新numJoin，防止并发覆盖
                baseMapper.update(null,
                        new LambdaUpdateWrapper<Party>()
                                .eq(Party::getId, partyId)
                                .setSql("num_join = GREATEST(0, num_join - 1)")
                                .set(Party::getUpdateTime, LocalDateTime.now()));
            }
            // ARCH-007修复: Redis操作移到事务提交后执行
            String joinKey = "feige:party:join:" + partyId;
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    redisTemplate.opsForSet().remove(joinKey, userId);
                }
            });
        }
    }

    @Override
    public List<PartyKind> getKindList(Integer schoolId) {
        LambdaQueryWrapper<PartyKind> wrapper = new LambdaQueryWrapper<>();
        // SVC-040修复: 使用schoolId过滤分类列表
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(PartyKind::getSchoolId, schoolId).or().isNull(PartyKind::getSchoolId);
        }
        wrapper.orderByAsc(PartyKind::getSortOrder);
        return partyKindMapper.selectList(wrapper);
    }

    @Override
    public List<PartyApplicantVO> getJoinList(String partyId) {
        LambdaQueryWrapper<PartyJoin> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(PartyJoin::getPartyId, partyId)
               .orderByDesc(PartyJoin::getJoinTime);
        List<PartyJoin> joins = partyJoinMapper.selectList(wrapper);
        if (joins.isEmpty()) {
            return List.of();
        }
        // PM-social P1-6(BUG-17): 联 user 表补齐昵称/头像 — 一次 listByIds 批量查询防 N+1
        List<String> userIds = joins.stream()
                .map(PartyJoin::getUserId)
                .filter(StringUtils::hasText)
                .distinct()
                .collect(Collectors.toList());
        Map<String, User> userMap = userIds.isEmpty()
                ? Map.of()
                : userService.listByIds(userIds).stream()
                        .collect(Collectors.toMap(User::getUserId, u -> u, (a, b) -> a));
        return joins.stream()
                .map(j -> toApplicantVO(j, j.getUserId() == null ? null : userMap.get(j.getUserId())))
                .collect(Collectors.toList());
    }

    /**
     * PM-social P1-6: PartyJoin → 报名人 VO。
     * 注销(3/4)/封禁(2)/用户记录缺失时降级显示（不透出真实昵称头像）：
     * 注销/缺失 → "已注销用户"，封禁 → "账号已封禁"，头像一律置空。
     * 注销用户 T2.4 已在库内匿名化昵称，此处为双保险兜底。
     */
    private PartyApplicantVO toApplicantVO(PartyJoin join, User user) {
        String nickName;
        String headimgUrl = null;
        Integer sex = null;
        if (user == null) {
            nickName = "已注销用户";
        } else {
            int userState = user.getUserState() != null ? user.getUserState() : 0;
            if (userState == 2) {
                nickName = "账号已封禁";
            } else if (userState == 3 || userState == 4) {
                nickName = "已注销用户";
            } else {
                nickName = user.getNickName();
                headimgUrl = user.getHeadimgUrl();
                sex = user.getSex();
            }
        }
        return new PartyApplicantVO(join.getId(), join.getPartyId(), join.getUserId(),
                join.getSchoolId(), join.getJoinTime(), join.getState(), nickName, headimgUrl, sex);
    }

    @Override
    public void checkCanViewApplicants(String partyId, String currentUserId) {
        // SEC-PARTY-CTL-02修复: 仅活动创建者可查看参加人员列表
        Party party = getById(partyId);
        if (party == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "活动不存在");
        }
        if (currentUserId == null || !currentUserId.equals(party.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅活动创建者可查看参加人员列表");
        }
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
               .eq(PartyJoin::getUserId, userId);
        // BUG-8修复: 踢出(state=0)仅允许从有效状态(state=1)迁移 — 原无条件UPDATE且始终扣减num_join，
        // 对已退出用户重复踢出会重复扣减，num_join低于真实人数导致容量判断失真、可超额加入
        if (state == 0) {
            wrapper.eq(PartyJoin::getState, 1);
        }
        wrapper.set(PartyJoin::getState, state);
        int rows = partyJoinMapper.update(null, wrapper);
        if (rows == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "参加记录不存在");
        }

        // 如果是踢出(state=0)，同时从Redis移除
        if (state == 0) {
            // ARCH-007修复: Redis操作移到事务提交后执行
            String joinKey = "feige:party:join:" + partyId;
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    redisTemplate.opsForSet().remove(joinKey, userId);
                }
            });

            // 修复Bug#53: 使用原子CAS更新numJoin，防止并发覆盖
            baseMapper.update(null,
                    new LambdaUpdateWrapper<Party>()
                            .eq(Party::getId, partyId)
                            .setSql("num_join = GREATEST(0, num_join - 1)")
                            .set(Party::getUpdateTime, LocalDateTime.now()));
            // P0-3: 通知被踢出成员
            sendPartyNotification(userId, operatorId, "你已被移出组局",
                    "你已被移出组局「" + safePartyTitle(party) + "」", partyId);
        } else if (state == 2) {
            // P0-3: 通知成员 — 报名已通过确认
            sendPartyNotification(userId, operatorId, "组局报名已确认",
                    "你在组局「" + safePartyTitle(party) + "」的报名已通过确认，记得准时参加", partyId);
        }
    }

    // ==================== P0-3: 组局通知接线 ====================

    /**
     * P0-3: 发送组局站内通知（走既有 MQ 通知管线 → Remind 落库 + WS 推送）。
     * 通知失败仅告警，不影响主流程。
     */
    private void sendPartyNotification(String toUserId, String fromUserId, String title, String content, String partyId) {
        if (!StringUtils.hasText(toUserId) || messageProducer == null) {
            return;
        }
        try {
            messageProducer.sendNotification(com.feige.service.mq.NotificationMessage.builder()
                    .type(com.feige.service.mq.NotificationMessage.NotificationType.SYSTEM)
                    .toUserId(toUserId)
                    .fromUserId(fromUserId)
                    .title(title)
                    .content(content)
                    .bizId(partyId)
                    .build());
        } catch (Exception e) {
            log.warn("组局通知发送失败: to={}, partyId={}, err={}", toUserId, partyId, e.getMessage());
        }
    }

    /** 防空/防超长取组局标题（通知文案用） */
    private String safePartyTitle(Party party) {
        String title = party.getTitle();
        if (!StringUtils.hasText(title)) {
            return String.valueOf(party.getId());
        }
        return title.length() > 30 ? title.substring(0, 30) + "…" : title;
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
        // 历史问题修复: 支持 status=2(已结束)，与 autoEndExpiredParties 一致
        if (status != 0 && status != 1 && status != 2) {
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
    @Transactional(rollbackFor = Exception.class)
    public void adminCloseParty(String partyId, String operatorId) {
        Party party = getById(partyId);
        if (party == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "组局不存在");
        }
        // 幂等: 已结束的组局重复关闭直接返回成功
        if (party.getStatus() != null && party.getStatus() == 2) {
            log.info("管理端关闭组局-幂等返回: partyId={}, operator={}", partyId, operatorId);
            return;
        }
        // 状态机校验: 仅进行中(status=1)的组局可被管理端关闭为已结束(2)
        if (party.getStatus() == null || party.getStatus() != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前组局状态不允许关闭");
        }
        // CAS原子更新，防止并发状态覆盖
        int affected = baseMapper.update(null,
                new LambdaUpdateWrapper<Party>()
                        .eq(Party::getId, partyId)
                        .eq(Party::getStatus, 1)
                        .set(Party::getStatus, 2)
                        .set(Party::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "组局状态已变更，请刷新后重试");
        }
        log.info("管理端关闭组局: partyId={}, operator={}", partyId, operatorId);
    }

    @Override
    public Page<Party> myJoins(String userId, int page, int pageSize) {
        // SVC-024修复: 先分页查PartyJoin再批量查Party，避免N+1查询
        Page<PartyJoin> joinPage = new Page<>(page, pageSize);
        LambdaQueryWrapper<PartyJoin> joinWrapper = new LambdaQueryWrapper<>();
        joinWrapper.eq(PartyJoin::getUserId, userId)
                   .ne(PartyJoin::getState, 0)
                   .orderByDesc(PartyJoin::getJoinTime);
        partyJoinMapper.selectPage(joinPage, joinWrapper);
        
        if (joinPage.getRecords().isEmpty()) {
            return new Page<>(page, pageSize, 0);
        }
        List<String> partyIds = joinPage.getRecords().stream()
                .map(PartyJoin::getPartyId)
                .collect(Collectors.toList());
        
        // 批量查询Party信息
        List<Party> parties = baseMapper.selectByIds(partyIds);
        java.util.Map<String, Party> partyMap = parties.stream()
                .collect(Collectors.toMap(p -> String.valueOf(p.getId()), p -> p, (a, b) -> a));
        
        // 保持与PartyJoin相同的顺序
        List<Party> orderedParties = joinPage.getRecords().stream()
                .map(j -> partyMap.get(j.getPartyId()))
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toList());
        
        Page<Party> result = new Page<>(page, pageSize, joinPage.getTotal());
        result.setRecords(orderedParties);
        return result;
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

    /**
     * BUG-P2-8修复: 组局自动结束
     * 定时任务每10分钟执行，将已到期活动状态从1(进行中)改为2(已结束)
     * 判断依据: Party.time < 当前时间 且 status=1
     */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 600000) // 10分钟
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void autoEndExpiredParties() {
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        // 查询已到期但状态仍为1(进行中)的组局
        List<Party> expiredParties = list(new LambdaQueryWrapper<Party>()
                .eq(Party::getStatus, 1)
                .lt(Party::getTime, now)
                .isNotNull(Party::getTime));
        if (expiredParties.isEmpty()) {
            return;
        }
        int endedCount = 0;
        // SVC-PARTY-03修复: 改为批量 UPDATE，避免逐条 CAS 更新
        if (!expiredParties.isEmpty()) {
            List<Integer> expiredIds = expiredParties.stream().map(Party::getId).toList();
            int affected = baseMapper.update(null,
                    new LambdaUpdateWrapper<Party>()
                            .in(Party::getId, expiredIds)
                            .eq(Party::getStatus, 1)
                            .set(Party::getStatus, 2)
                            .set(Party::getUpdateTime, LocalDateTime.now()));
            endedCount = affected;
            if (affected > 0) {
                log.info("组局自动结束任务完成: 批量结束 {} 个活动", affected);
            }
        }
    }

    /**
     * DIMC-03 (dim-consistency B-5): 组织者注销时批量结束其进行中(status=1)的组局。
     *
     * 语义边界:
     *  - CAS 批量 UPDATE（WHERE user_id=? AND status=1）置已结束(2)，与 autoEndExpiredParties /
     *    adminCloseParty 同一终态口径；已被并发结束的行 affected 不计入，幂等可重入；
     *  - 已报名成员席位记录保持，前端按"已结束"展示；付费组局履约回调 joinParty 仅在
     *    status=1 时占名额收款，置 2 后报名入口自然关闭，不再产生新的代收资金；
     *  - 存量已代收资金（已报名未消费）由管理端既有退改通道处理，不在本方法重复实现。
     *
     * 事务语义: 不加 @Transactional — 调用方（deleteAccount）有事务则天然加入；
     * 整体 try-catch，绝不向调用方抛出阻断注销主流程。
     */
    @Override
    public int endOpenPartiesForDeletion(String organizerId) {
        if (!org.springframework.util.StringUtils.hasText(organizerId)) {
            return 0;
        }
        try {
            int affected = baseMapper.update(null,
                    new LambdaUpdateWrapper<Party>()
                            .eq(Party::getUserId, organizerId)
                            .eq(Party::getStatus, 1)
                            .set(Party::getStatus, 2)
                            .set(Party::getUpdateTime, LocalDateTime.now()));
            if (affected > 0) {
                log.info("注销清理-组织者进行中组局批量结束: organizerId={}, ended={}", organizerId, affected);
            }
            return affected;
        } catch (Exception e) {
            log.error("注销清理-组织者组局结束失败(留人工兜底): organizerId={}, err={}", organizerId, e.getMessage(), e);
            return 0;
        }
    }
}
