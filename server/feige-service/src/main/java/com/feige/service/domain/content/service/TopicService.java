package com.feige.service.domain.content.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.domain.content.entity.Topic;
import com.feige.service.domain.content.entity.TopicSubscribe;
import com.feige.service.domain.content.mapper.TopicMapper;
import com.feige.service.domain.content.mapper.TopicSubscribeMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * P3-21: 话题服务
 *
 * 话题深度运营：话题详情页（简介/帖数/订阅）、话题订阅推送、官方话题
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TopicService extends ServiceImpl<TopicMapper, Topic> {

    private final TopicSubscribeMapper topicSubscribeMapper;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    /**
     * 获取或创建话题（按名称）
     * BUG-17 修复: 增加名称合法性校验（防空名/超长名刷表）；
     * 并发同名创建时捕获 DuplicateKeyException 幂等回查
     *（topic.name 唯一索引需 DDL 迁移兜底，见交接清单）
     */
    @Transactional(rollbackFor = Exception.class)
    public Topic getOrCreateByName(String name) {
        // BUG-17: 基础频控式校验 — 空名/超长名直接拒绝，抬高任意刷表成本
        if (name == null || name.isBlank()) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "话题名称不能为空");
        }
        String trimmed = name.trim();
        if (trimmed.length() > 30) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "话题名称过长");
        }
        Topic topic = getOne(new LambdaQueryWrapper<Topic>()
                .eq(Topic::getName, trimmed));
        if (topic == null) {
            topic = new Topic();
            topic.setName(trimmed);
            topic.setPostCount(0);
            topic.setSubscribeCount(0);
            topic.setIsOfficial(0);
            topic.setState(0);
            topic.setCreateTime(LocalDateTime.now());
            topic.setUpdateTime(LocalDateTime.now());
            try {
                save(topic);
                log.info("话题自动创建: name={}, id={}", trimmed, topic.getId());
            } catch (org.springframework.dao.DuplicateKeyException e) {
                // BUG-17: 并发同名创建 — 唯一键冲突时幂等回查
                topic = getOne(new LambdaQueryWrapper<Topic>().eq(Topic::getName, trimmed));
                if (topic == null) {
                    throw e;
                }
            }
        }
        return topic;
    }

    /**
     * 帖子发布时更新话题帖数
     */
    @Transactional(rollbackFor = Exception.class)
    public void incrementPostCount(String topicName) {
        if (topicName == null || topicName.isEmpty()) return;
        Topic topic = getOrCreateByName(topicName);
        update(new LambdaUpdateWrapper<Topic>()
                .eq(Topic::getId, topic.getId())
                .setSql("post_count = post_count + 1"));
        // BUG-17: 失效全部热门话题缓存（此前固定清 hot:10，limit!=10 的缓存最长 10 分钟陈旧）
        evictHotTopicCache();
    }

    /**
     * 订阅/取消订阅话题
     * BUG-17 修复: 先校验话题存在 — 此前订阅不存在的 topicId 会插入孤儿订阅关系，
     * 且 subscribe_count+1 的 update 匹配 0 行被忽略，产生错误计数
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean toggleSubscribe(String topicId, String userId) {
        Topic topic = getById(topicId);
        if (topic == null) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "话题不存在");
        }
        TopicSubscribe existing = topicSubscribeMapper.selectOne(
                new LambdaQueryWrapper<TopicSubscribe>()
                        .eq(TopicSubscribe::getUserId, userId)
                        .eq(TopicSubscribe::getTopicId, topicId));
        if (existing != null) {
            topicSubscribeMapper.deleteById(existing.getId());
            // 递减订阅数
            update(new LambdaUpdateWrapper<Topic>()
                    .eq(Topic::getId, topicId)
                    .setSql("subscribe_count = GREATEST(0, subscribe_count - 1)"));
            // BUG-17: 失效全部热门话题缓存
            evictHotTopicCache();
            return false;
        } else {
            TopicSubscribe sub = new TopicSubscribe();
            sub.setUserId(userId);
            sub.setTopicId(topicId);
            sub.setCreateTime(LocalDateTime.now());
            topicSubscribeMapper.insert(sub);
            // 递增订阅数
            update(new LambdaUpdateWrapper<Topic>()
                    .eq(Topic::getId, topicId)
                    .setSql("subscribe_count = subscribe_count + 1"));
            // BUG-17: 失效全部热门话题缓存
            evictHotTopicCache();
            return true;
        }
    }

    /**
     * 检查用户是否订阅了话题
     */
    public boolean isSubscribed(String topicId, String userId) {
        Long count = topicSubscribeMapper.selectCount(
                new LambdaQueryWrapper<TopicSubscribe>()
                        .eq(TopicSubscribe::getUserId, userId)
                        .eq(TopicSubscribe::getTopicId, topicId));
        return count != null && count > 0;
    }

    /**
     * 获取热门话题 (Redis 缓存 10 分钟)
     * BUG-17: limit 夹紧到 [1,50]，防止任意 limit 刷缓存 key/危险 SQL
     */
    @SuppressWarnings("unchecked")
    public List<Topic> getHotTopics(int limit) {
        if (limit <= 0) limit = 10;
        if (limit > 50) limit = 50;
        String cacheKey = "feige:topic:hot:" + limit;
        try {
            String cached = redisTemplate.opsForValue().get(cacheKey);
            if (cached != null) {
                return objectMapper.readValue(cached, List.class);
            }
        } catch (Exception e) {
            log.warn("读取热门话题缓存失败: {}", e.getMessage());
        }
        List<Topic> topics = list(new LambdaQueryWrapper<Topic>()
                .eq(Topic::getState, 0)
                .orderByDesc(Topic::getPostCount)
                .last("LIMIT " + limit));
        try {
            redisTemplate.opsForValue().set(cacheKey,
                    objectMapper.writeValueAsString(topics), Duration.ofMinutes(10));
        } catch (Exception e) {
            log.warn("写入热门话题缓存失败: {}", e.getMessage());
        }
        return topics;
    }

    /**
     * 获取官方话题 (Redis 缓存 30 分钟)
     */
    @SuppressWarnings("unchecked")
    public List<Topic> getOfficialTopics() {
        String cacheKey = "feige:topic:official";
        try {
            String cached = redisTemplate.opsForValue().get(cacheKey);
            if (cached != null) {
                return objectMapper.readValue(cached, List.class);
            }
        } catch (Exception e) {
            log.warn("读取官方话题缓存失败: {}", e.getMessage());
        }
        List<Topic> topics = list(new LambdaQueryWrapper<Topic>()
                .eq(Topic::getState, 0)
                .eq(Topic::getIsOfficial, 1)
                .orderByDesc(Topic::getCreateTime));
        try {
            redisTemplate.opsForValue().set(cacheKey,
                    objectMapper.writeValueAsString(topics), Duration.ofMinutes(30));
        } catch (Exception e) {
            log.warn("写入官方话题缓存失败: {}", e.getMessage());
        }
        return topics;
    }

    /**
     * 获取用户订阅的话题列表
     */
    public List<Topic> getUserSubscribedTopics(String userId) {
        List<TopicSubscribe> subs = topicSubscribeMapper.selectList(
                new LambdaQueryWrapper<TopicSubscribe>()
                        .eq(TopicSubscribe::getUserId, userId));
        if (subs.isEmpty()) return List.of();
        List<String> topicIds = subs.stream().map(TopicSubscribe::getTopicId).toList();
        return list(new LambdaQueryWrapper<Topic>()
                .in(Topic::getId, topicIds)
                .eq(Topic::getState, 0));
    }

    // ============ P2: 话题运营后台 ============

    /**
     * 管理端分页查询话题（含停用）
     */
    public Page<Topic> pageForAdmin(int page, int pageSize, String keyword) {
        LambdaQueryWrapper<Topic> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isEmpty()) {
            wrapper.like(Topic::getName, keyword);
        }
        wrapper.orderByDesc(Topic::getPostCount);
        return page(new Page<>(page, pageSize), wrapper);
    }

    /**
     * 设置/取消官方话题（清官方与热门缓存）
     * V12-3: 补 operator 定责日志；热点缓存改调 {@link #evictHotTopicCache()}（SCAN 前缀全清）—
     * 热点列表返回完整 Topic 实体（含 isOfficial），仅清 hot:10 会让 hot:20/50 等键最长 10 分钟陈旧
     */
    public void setOfficial(String topicId, boolean official) {
        Topic topic = getById(topicId);
        if (topic == null) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "话题不存在");
        }
        int prevIsOfficial = topic.getIsOfficial() == null ? 0 : topic.getIsOfficial();
        Topic update = new Topic();
        update.setId(topicId);
        update.setIsOfficial(official ? 1 : 0);
        update.setUpdateTime(java.time.LocalDateTime.now());
        updateById(update);
        redisTemplate.delete("feige:topic:official");
        evictHotTopicCache();
        log.info("管理员变更话题官方标识: topicId={}, name={}, isOfficial {} → {}, operator={}",
                topicId, topic.getName(), prevIsOfficial, official ? 1 : 0,
                com.feige.common.security.SecurityUtils.getCurrentUserId());
    }

    /**
     * 启用/停用话题（state=1 停用后不在前端露出）
     * V12-3: 补 operator 定责日志；热点缓存改调 {@link #evictHotTopicCache()}（SCAN 前缀全清）—
     * 此前仅删固定的 feige:topic:hot:10，停用话题后 hot:20/30/50 等键最长 10 分钟仍展示已停用话题
     */
    public void setState(String topicId, int state) {
        Topic topic = getById(topicId);
        if (topic == null) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "话题不存在");
        }
        int prevState = topic.getState() == null ? 0 : topic.getState();
        Topic update = new Topic();
        update.setId(topicId);
        update.setState(state == 1 ? 1 : 0);
        update.setUpdateTime(java.time.LocalDateTime.now());
        updateById(update);
        redisTemplate.delete("feige:topic:official");
        evictHotTopicCache();
        log.info("管理员变更话题状态: topicId={}, name={}, state {} → {}, operator={}",
                topicId, topic.getName(), prevState, state == 1 ? 1 : 0,
                com.feige.common.security.SecurityUtils.getCurrentUserId());
    }

    /**
     * BUG-17 修复: 按前缀失效全部热门话题缓存。
     * 帖数/订阅数变化此前只清固定的 "feige:topic:hot:10"，
     * 客户端传 limit=20 等时会拿到最长 10 分钟的陈旧缓存。
     * 使用 SCAN 匹配 feige:topic:hot:* 逐个删除（非阻塞，不使用 keys 命令）。
     */
    private void evictHotTopicCache() {
        try {
            java.util.Set<String> keys = new java.util.HashSet<>();
            org.springframework.data.redis.core.ScanOptions options =
                    org.springframework.data.redis.core.ScanOptions.scanOptions()
                            .match("feige:topic:hot:*").count(100).build();
            try (org.springframework.data.redis.core.Cursor<String> cursor = redisTemplate.scan(options)) {
                while (cursor.hasNext()) {
                    keys.add(cursor.next());
                }
            }
            if (!keys.isEmpty()) {
                redisTemplate.delete(keys);
            }
        } catch (Exception e) {
            // SCAN 失败时降级清理最常用的默认 key，保证基本一致性
            log.warn("按前缀清除热门话题缓存失败，降级清理默认key: {}", e.getMessage());
            try {
                redisTemplate.delete("feige:topic:hot:10");
            } catch (Exception ignored) {
                // Redis 不可用时无法清理，依赖 10 分钟 TTL 兜底
            }
        }
    }
}
