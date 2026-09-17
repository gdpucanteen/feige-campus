package com.feige.service.domain.social.service.impl;

import com.feige.service.domain.operation.service.PopupNoRemindService;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.social.service.WeChatWorkService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.*;

/**
 * 企业微信服务实现
 * 任务#6: 进群弹窗 — 企微API集成
 *
 * 功能:
 * 1. 获取企微 access_token (corpId + corpSecret → /cgi-bin/gettoken)
 * 2. 获取群成员列表 (/cgi-bin/externalcontact/groupchat/get)
 * 3. 判断用户是否在群中
 * 4. 判断是否展示进群弹窗
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WeChatWorkServiceImpl implements WeChatWorkService {

    private final BbsConfigService bbsConfigService;
    private final PopupNoRemindService popupNoRemindService;
    private final StringRedisTemplate redisTemplate;

    private static final String ACCESS_TOKEN_CACHE_KEY = "feige:wecom:access_token:";
    private static final String QYAPI_BASE = "https://qyapi.weixin.qq.com/cgi-bin";

    private final RestClient restClient = RestClient.builder().build();

    @Override
    public String getAccessToken(String corpId, String corpSecret) {
        String cacheKey = ACCESS_TOKEN_CACHE_KEY + corpId;
        String cached = redisTemplate.opsForValue().get(cacheKey);
        if (StringUtils.hasText(cached)) {
            return cached;
        }

        try {
            Map<String, Object> response = restClient.get()
                    .uri(QYAPI_BASE + "/gettoken?corpid={corpId}&corpsecret={corpSecret}", corpId, corpSecret)
                    .retrieve()
                    .body(new org.springframework.core.ParameterizedTypeReference<Map<String, Object>>() {});

            if (response != null && Integer.valueOf(0).equals(response.get("errcode"))) {
                String token = (String) response.get("access_token");
                // 修复: expires_in 可能被 JSON 反序列化为 Integer 或 Long，用 Number 安全转换
                Object expiresInObj = response.get("expires_in");
                int expiresIn = expiresInObj instanceof Number ? ((Number) expiresInObj).intValue() : 7200;
                redisTemplate.opsForValue().set(cacheKey, token, Duration.ofSeconds(expiresIn - 300));
                return token;
            } else {
                // A5(可观测性审计)修复: 全量响应可能含 corp access_token，只输出 errcode/errmsg 摘要
                log.error("获取企微access_token失败: errcode={}, errmsg={}",
                        response != null ? response.get("errcode") : "empty-response",
                        response != null ? response.get("errmsg") : null);
                return null;
            }
        } catch (Exception e) {
            log.error("获取企微access_token异常: corpId={}", corpId, e);
            return null;
        }
    }

    @Override
    public List<String> getGroupMemberIds(String accessToken, String groupId) {
        try {
            Map<String, Object> body = Map.of("chat_id", groupId, "limit", 1000);
            Map<String, Object> response = restClient.post()
                    .uri(QYAPI_BASE + "/externalcontact/groupchat/get?access_token={token}", accessToken)
                    .body(body)
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {});

            if (response != null && Integer.valueOf(0).equals(response.get("errcode"))) {
                Object chatInfoObj = response.get("group_chat");
                if (chatInfoObj instanceof Map<?, ?> chatInfoRaw) {
                    Object membersObj = chatInfoRaw.get("member_list");
                    if (membersObj instanceof List<?> membersRaw) {
                        return membersRaw.stream()
                                .filter(m -> m instanceof Map<?, ?>)
                                .map(m -> (Map<?, ?>) m)
                                .map(m -> m.get("userid"))
                                .filter(o -> o instanceof String)
                                .map(o -> (String) o)
                                .filter(StringUtils::hasText)
                                .toList();
                    }
                }
            }
        } catch (Exception e) {
            log.error("获取群成员列表异常: groupId={}", groupId, e);
        }
        return Collections.emptyList();
    }

    @Override
    public boolean isUserInGroup(String userId, String schoolId) {
        // 从BbsConfig获取企微配置
        Long parsedSchoolId;
        try {
            parsedSchoolId = Long.valueOf(schoolId);
        } catch (NumberFormatException e) {
            log.warn("schoolId 格式无效: {}, 跳过群成员检查", schoolId);
            return true; // 无效schoolId则不弹窗
        }
        Map<String, Object> config = bbsConfigService.getConfigAsMap("wecom_group_config", parsedSchoolId);
        if (config == null || config.isEmpty()) {
            log.debug("未配置企微群聊信息: schoolId={}", schoolId);
            return true; // 未配置则不弹窗
        }

        String corpId = (String) config.get("corpId");
        String corpSecret = (String) config.get("corpSecret");
        String groupId = (String) config.get("groupId");

        if (!StringUtils.hasText(corpId) || !StringUtils.hasText(corpSecret) || !StringUtils.hasText(groupId)) {
            return true;
        }

        String token = getAccessToken(corpId, corpSecret);
        if (token == null) {
            log.warn("企微access_token获取失败，跳过群成员检查");
            return true;
        }

        List<String> memberIds = getGroupMemberIds(token, groupId);
        return memberIds.contains(userId);
    }

    @Override
    public Map<String, Object> checkPopup(String userId, String schoolId) {
        Map<String, Object> result = new HashMap<>();
        result.put("showPopup", false);

        if (!StringUtils.hasText(userId) || !StringUtils.hasText(schoolId)) {
            return result;
        }

        // 解析 schoolId，防止 NumberFormatException
        Long parsedSchoolId;
        try {
            parsedSchoolId = Long.valueOf(schoolId);
        } catch (NumberFormatException e) {
            log.warn("checkPopup: schoolId 格式无效: {}", schoolId);
            return result;
        }

        // 1. 检查用户是否已设置"不再提醒"（通过 operation 上下文服务调用，避免跨上下文访问 Mapper）
        if (popupNoRemindService.hasNoRemind(userId, "group_join", parsedSchoolId)) {
            return result;
        }

        // 2. 检查用户是否已在群中
        boolean inGroup = isUserInGroup(userId, schoolId);
        if (inGroup) {
            return result;
        }

        // 3. 需要展示弹窗
        result.put("showPopup", true);
        Map<String, Object> config = bbsConfigService.getConfigAsMap("wecom_group_config", parsedSchoolId);
        if (config != null) {
            result.put("groupName", config.get("groupName"));
            result.put("groupQrCode", config.get("groupQrCode"));
            result.put("description", config.get("description"));
        }
        return result;
    }

    @Override
    public void setNoRemind(String userId, String popupType, Long schoolId) {
        // 委托 operation 上下文服务处理（含白名单校验 + 幂等插入），避免跨上下文访问 Mapper
        popupNoRemindService.setNoRemind(userId, popupType, schoolId);
    }
}
