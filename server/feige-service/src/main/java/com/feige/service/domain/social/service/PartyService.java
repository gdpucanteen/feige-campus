package com.feige.service.domain.social.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.feige.common.config.ImageUrlSerializer;
import com.feige.service.domain.social.entity.Party;
import com.feige.service.domain.social.entity.PartyKind;

import java.time.LocalDateTime;
import java.util.List;

/**
* 组局服务接口
*/
public interface PartyService extends IService<Party> {

/** 创建组局活动 */
void createParty(Party party);

/** 分页查询活动列表 */
void pageParties(Page<Party> page, Integer schoolId);

/** 获取活动详情 */
Party getPartyDetail(String id);

/** 加入活动 */
void joinParty(String partyId, String userId);

/** 退出活动 */
void leaveParty(String partyId, String userId);

/** P0-4: 查询用户是否已加入组局（state=1 已报名 / state=2 已确认 均视为已加入） */
boolean hasJoined(String partyId, String userId);

/** 获取组局分类列表 */
List<PartyKind> getKindList(Integer schoolId);

/** 获取活动参加人员列表（已联表补齐昵称/头像） */
List<PartyApplicantVO> getJoinList(String partyId);

/**
 * PM-social P1-6(BUG-17): 报名人 VO — PartyJoin 联 user 表补齐公开展示字段。
 * 字段名对齐小程序 party/manage 页既有读取（item.nickName / item.headimgUrl）。
 * headimgUrl 沿用 User 实体同款 CDN 改写序列化，避免裸 OSS 源站域名外泄。
 */
record PartyApplicantVO(
        String id,
        String partyId,
        String userId,
        Integer schoolId,
        LocalDateTime joinTime,
        /** 0=已退出/被踢出 1=已报名 2=已确认 */
        Integer state,
        String nickName,
        @JsonSerialize(using = ImageUrlSerializer.class) String headimgUrl,
        /** 1=男 2=女（降级显示时为 null） */
        Integer sex
) {}

/** SEC-PARTY-CTL-02: 校验用户是否有权查看活动参加人员（仅创建者） */
void checkCanViewApplicants(String partyId, String currentUserId);

/** 更新参加人员状态 (0=踢出, 2=确认) — 需验证创建者权限 */
void updateJoinState(String partyId, String userId, int state, String operatorId);

/** 更新组局状态 (0=删除/关闭, 1=正常) — 需验证创建者权限 */
void updatePartyStatus(String partyId, int status, String operatorId);

/** 管理端强制关闭组局 (status→2 已结束)，绕过创建者校验但保留状态机校验。
 *  幂等: 组局已是已结束(status=2)时直接返回成功。 */
void adminCloseParty(String partyId, String operatorId);

/** 我加入的组局 */
Page<Party> myJoins(String userId, int page, int pageSize);

/** 我创建的组局 */
Page<Party> myPosts(String userId, int page, int pageSize);

/** 搜索组局 */
Page<Party> search(String keyword, Integer kindId, Integer schoolId, int page, int pageSize);

/** 总参与人数 */
int totalPeople(Integer schoolId);

/** BUG-P2-8: 定时自动结束到期组局 */
void autoEndExpiredParties();

/**
 * DIMC-03 (dim-consistency B-5): 组织者注销时结束其名下进行中(status=1)的组局 —
 * CAS 批量置已结束(status=2)，堵住"组织者注销后付费组局仍可报名收款、无人组织烂尾"。
 * <p>仅 status=1 的行被置 2（单条 CAS 语义的批量版），已结束/已删除的行天然跳过，幂等可重入；
 * 已报名成员的席位记录保持，前端按"已结束"展示。
 * <p>整体 try-catch，失败仅 log.error 留人工兜底，绝不向调用方抛出。
 *
 * @param organizerId 注销组织者用户ID
 * @return 实际结束的组局数量
 */
int endOpenPartiesForDeletion(String organizerId);
}
