package com.feige.service.domain.content.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.domain.content.entity.Topic;
import com.feige.service.domain.content.entity.TopicSubscribe;
import com.feige.service.domain.content.mapper.TopicMapper;
import com.feige.service.domain.content.mapper.TopicSubscribeMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    /**
     * 获取或创建话题（按名称）
     */
    @Transactional(rollbackFor = Exception.class)
    public Topic getOrCreateByName(String name) {
        Topic topic = getOne(new LambdaQueryWrapper<Topic>()
                .eq(Topic::getName, name));
        if (topic == null) {
            topic = new Topic();
            topic.setName(name);
            topic.setPostCount(0);
            topic.setSubscribeCount(0);
            topic.setIsOfficial(0);
            topic.setState(0);
            topic.setCreateTime(LocalDateTime.now());
            topic.setUpdateTime(LocalDateTime.now());
            save(topic);
            log.info("话题自动创建: name={}, id={}", name, topic.getId());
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
    }

    /**
     * 订阅/取消订阅话题
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean toggleSubscribe(String topicId, String userId) {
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
     * 获取热门话题
     */
    public List<Topic> getHotTopics(int limit) {
        return list(new LambdaQueryWrapper<Topic>()
                .eq(Topic::getState, 0)
                .orderByDesc(Topic::getPostCount)
                .last("LIMIT " + limit));
    }

    /**
     * 获取官方话题
     */
    public List<Topic> getOfficialTopics() {
        return list(new LambdaQueryWrapper<Topic>()
                .eq(Topic::getState, 0)
                .eq(Topic::getIsOfficial, 1)
                .orderByDesc(Topic::getCreateTime));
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
}
