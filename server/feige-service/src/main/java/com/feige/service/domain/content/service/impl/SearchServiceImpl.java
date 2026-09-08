package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.service.PlateService;
import com.feige.service.domain.content.service.SearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * 搜索Service实现
 * 统一封装ES优先/MySQL降级的搜索逻辑
 * 重构: 从SearchController和CommonApiController中迁移搜索业务逻辑
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SearchServiceImpl implements SearchService {

    private final ContentService contentService;
    private final EsSearchService esSearchService;
    private final StringRedisTemplate redisTemplate;
    private final PlateService plateService;
    private final com.feige.service.domain.user.mapper.UserMapper userMapper; // P1-3: 用户搜索

    @Override
    public Map<String, Object> searchContent(String keyword, int schoolId, int pageNum, int pageSize,
                                              Integer searchDuration, String userId) {
        // Bug #150: keyword长度限制，超长输入直接拒绝，避免截断导致搜索语义错误或性能问题
        if (keyword == null || keyword.trim().isEmpty()) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "搜索关键词不能为空");
        }
        if (keyword.length() > 50) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "搜索关键词过长，请限制在50字符以内");
        }
        // 记录用户搜索词到Redis ZSet，用于hotKeywords统计
        try {
            String hotKey = "search:keywords:" + schoolId;
            redisTemplate.opsForZSet().incrementScore(hotKey, keyword.trim(), 1);
            redisTemplate.expire(hotKey, 24, java.util.concurrent.TimeUnit.HOURS);
        } catch (Exception e) {
            log.warn("记录搜索关键词失败: {}", e.getMessage());
        }
        // 优先使用ES搜索
        if (esSearchService.isAvailable()) {
            try {
                List<Content> esResults = esSearchService.search(keyword, schoolId,
                        (pageNum - 1) * pageSize, pageSize, searchDuration);
                if (!esResults.isEmpty()) {
                    // BUG-4 修复: ES 结果此前原样返回，"仅自己可见"帖经 ES _source 全文泄露。
                    // 查看者身份以 JWT 为准（不用客户端参数），并回查 DB 做权威可见性过滤
                    //（ES 索引不含 visibleRange 字段，见 BUG-3）
                    String viewer = com.feige.common.security.SecurityUtils.getCurrentUserId();
                    List<Content> visibleResults = contentService.filterVisible(esResults, viewer);
                    Map<String, Object> result = new HashMap<>();
                    if (visibleResults.isEmpty()) {
                        result.put("list", List.of());
                        result.put("total", 0);
                        result.put("page", pageNum);
                        result.put("pageSize", pageSize);
                        result.put("source", "elasticsearch");
                        return result;
                    }
                    result.put("list", visibleResults);
                    // Bug修复: ES搜索的total应该从ES响应获取，但当前接口返回List无法获取total
                    // 临时方案: 如果返回结果等于pageSize，说明可能还有更多数据，使用MySQL获取准确total
                    if (visibleResults.size() < pageSize) {
                        // 返回结果少于页面大小，说明是最后一页，total可直接计算
                        result.put("total", (long) (pageNum - 1) * pageSize + visibleResults.size());
                    } else {
                        // 无法确定是否有更多页，降级为MySQL获取准确total
                        LambdaQueryWrapper<Content> totalWrapper = new LambdaQueryWrapper<Content>()
                                .eq(Content::getSchoolId, schoolId)
                                .eq(Content::getContentState, 0);
                        // BUG-9 修复: like OR like 必须用 and(...) 分组。
                        // 原写法生成的 SQL 为 title LIKE ? OR content_text LIKE ? AND school_id=? AND content_state=0，
                        // AND 优先级高于 OR，等价于 (title命中) OR (正文命中 AND 本校 AND 正常)，
                        // 标题命中的其他学校/已下架帖子全部被计入 total，分页总数虚高
                        totalWrapper.and(w -> w.like(Content::getTitle, keyword)
                                .or().like(Content::getContentText, keyword));
                        // BUG-4: total 与结果集同口径，按可见范围过滤
                        if (viewer != null) {
                            totalWrapper.and(w -> w.eq(Content::getVisibleRange, 0)
                                    .or().eq(Content::getUserId, viewer));
                        } else {
                            totalWrapper.eq(Content::getVisibleRange, 0);
                        }
                        Page<Content> mysqlTotal = contentService.page(new Page<>(1, 1), totalWrapper);
                        result.put("total", mysqlTotal.getTotal());
                    }
                    result.put("page", pageNum);
                    result.put("pageSize", pageSize);
                    result.put("source", "elasticsearch");
                    return result;
                }
            } catch (Exception e) {
                log.warn("ES搜索失败，降级为MySQL: {}", e.getMessage());
            }
        }

        // 降级为MySQL搜索
        Page<Content> mysqlResult = mysqlSearch(keyword, schoolId, pageNum, pageSize, searchDuration);
        Map<String, Object> result = new HashMap<>();
        result.put("list", mysqlResult.getRecords());
        result.put("total", mysqlResult.getTotal());
        result.put("page", pageNum);
        result.put("pageSize", pageSize);
        result.put("source", "mysql");
        return result;
    }

    @Override
    public Page<Content> searchUserContent(String searchUserId, int schoolId, int pageNum, int pageSize) {
        return contentService.getUserContents(pageNum, pageSize, searchUserId, schoolId);
    }

    @Override
    public Page<Content> searchHistory(int schoolId, int pageNum, int pageSize, int duration, String userId) {
        return contentService.getHistoryContents(pageNum, pageSize, schoolId, "hot", -1, duration, userId);
    }

    @Override
    public List<String> suggest(String prefix, Integer schoolId) {
        // Redis 缓存检查
        String cacheKey = "search:suggest:" + (schoolId != null ? schoolId : 0) + ":" + prefix;
        try {
            String cached = redisTemplate.opsForValue().get(cacheKey);
            if (cached != null) {
                return Arrays.asList(cached.split("\\|"));
            }
        } catch (Exception e) {
            log.warn("读取搜索建议缓存失败: {}", e.getMessage());
        }

        // 先尝试ES
        if (esSearchService.isAvailable()) {
            List<String> esSuggestions = esSearchService.suggest(prefix, schoolId);
            if (!esSuggestions.isEmpty()) {
                // 写入缓存（30秒过期）
                try {
                    redisTemplate.opsForValue().set(cacheKey, String.join("|", esSuggestions), java.time.Duration.ofSeconds(30));
                } catch (Exception e) {
                    log.warn("写入搜索建议缓存失败: {}", e.getMessage());
                }
                return esSuggestions;
            }
        }

        // 降级为MySQL
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(Content::getTitle, prefix);
        if (schoolId != null && schoolId > 0) wrapper.eq(Content::getSchoolId, schoolId);
        wrapper.eq(Content::getContentState, 0);
        // S15修复: 用 Page 对象替代 .last("LIMIT") 防止SQL注入
        Page<Content> suggestPage = contentService.page(new Page<>(1, 10), wrapper);
        List<Content> contents = suggestPage.getRecords();

        List<String> result = contents.stream()
                .map(Content::getTitle)
                .filter(Objects::nonNull)
                .toList();

        // 写入缓存
        if (!result.isEmpty()) {
            try {
                redisTemplate.opsForValue().set(cacheKey, String.join("|", result), java.time.Duration.ofSeconds(30));
            } catch (Exception e) {
                log.warn("写入搜索建议缓存失败: {}", e.getMessage());
            }
        }

        return result;
    }

    @Override
    public List<String> hotKeywords(Integer schoolId) {
        // Bug #151修复: hotKeywords应返回热门搜索词，而非帖子标题
        // 改用Redis ZSet存储用户搜索词，按搜索次数排序
        String cacheKey = "search:hot:" + (schoolId != null ? schoolId : 0);
        String zsetKey = "search:keywords:" + (schoolId != null ? schoolId : 0);

        // Redis 缓存检查（5分钟过期）
        try {
            String cached = redisTemplate.opsForValue().get(cacheKey);
            if (cached != null && !cached.isEmpty()) {
                return Arrays.asList(cached.split("\\|"));
            }
        } catch (Exception e) {
            log.warn("读取热门搜索缓存失败: {}", e.getMessage());
        }

        List<String> result = new ArrayList<>();
        try {
            // 从ZSet中获取搜索次数最多的20个关键词
            Set<String> topKeywords = redisTemplate.opsForZSet().reverseRange(zsetKey, 0, 19);
            if (topKeywords != null && !topKeywords.isEmpty()) {
                result = new ArrayList<>(topKeywords);
            }
        } catch (Exception e) {
            log.warn("读取搜索关键词ZSet失败: {}", e.getMessage());
        }

        // 如果ZSet为空（系统刚启动无搜索记录），降级为取帖子标题
        if (result.isEmpty()) {
            LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<>();
            if (schoolId != null && schoolId > 0) wrapper.eq(Content::getSchoolId, schoolId);
            wrapper.eq(Content::getContentState, 0);
            wrapper.orderByDesc(Content::getUpNum);
            Page<Content> hotPage = contentService.page(new Page<>(1, 20), wrapper);
            result = hotPage.getRecords().stream()
                    .map(Content::getTitle)
                    .filter(Objects::nonNull)
                    .toList();
        }

        // 写入缓存（5分钟过期）
        if (!result.isEmpty()) {
            try {
                redisTemplate.opsForValue().set(cacheKey, String.join("|", result), java.time.Duration.ofMinutes(5));
            } catch (Exception e) {
                log.warn("写入热门搜索缓存失败: {}", e.getMessage());
            }
        }

        return result;
    }

    @Override
    public Map<String, Object> globalSearch(String keyword, Integer schoolId, int limit) {
        Map<String, Object> result = new HashMap<>();

        // 搜索帖子
        LambdaQueryWrapper<Content> contentWrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) contentWrapper.eq(Content::getSchoolId, schoolId);
        contentWrapper.and(w -> w.like(Content::getTitle, keyword)
                .or().like(Content::getContentText, keyword));
        contentWrapper.eq(Content::getContentState, 0)
                .orderByDesc(Content::getUpNum);
        // S15修复: 用 Page 对象替代 .last("LIMIT " + limit) 防止SQL拼接注入
        Page<Content> contentPage = contentService.page(new Page<>(1, limit), contentWrapper);
        result.put("contents", contentPage.getRecords());

        // 搜索板块
        LambdaQueryWrapper<Plate> plateWrapper = new LambdaQueryWrapper<>();
        plateWrapper.like(Plate::getName, keyword);
        if (schoolId != null && schoolId > 0) plateWrapper.eq(Plate::getSchoolId, schoolId);
        // S15修复: 用 Page 对象替代 .last("LIMIT " + limit)
        Page<Plate> platePage = plateService.page(new Page<>(1, limit), plateWrapper);
        result.put("plates", platePage.getRecords());

        return result;
    }

    @Override
    public List<Content> getHotContents(Integer schoolId, int limit) {
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Content::getContentState, 0);
        if (schoolId != null && schoolId > 0) wrapper.eq(Content::getSchoolId, schoolId);
        wrapper.orderByDesc(Content::getUpNum);
        // S15修复: 用 Page 对象替代 .last("LIMIT " + limit)
        Page<Content> hotPage = contentService.page(new Page<>(1, limit), wrapper);
        return hotPage.getRecords();
    }

    /**
     * MySQL LIKE搜索（降级方案）
     */
    private Page<Content> mysqlSearch(String keyword, int schoolId, int pageNum, int pageSize,
                                       Integer searchDuration) {
        log.info("MySQL搜索(降级): keyword={}, schoolId={}", keyword, schoolId);

        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Content::getSchoolId, schoolId);
        wrapper.eq(Content::getContentState, 0);
        // BUG-4 修复: 降级查询此前只过滤 schoolId+contentState，从未过滤 visibleRange，
        // "仅自己可见"帖可被检索到。查看者身份以 JWT 为准（客户端 userId 参数形同虚设，忽略之）
        String viewer = com.feige.common.security.SecurityUtils.getCurrentUserId();
        if (viewer != null) {
            wrapper.and(w -> w.eq(Content::getVisibleRange, 0)
                    .or().eq(Content::getUserId, viewer));
        } else {
            wrapper.eq(Content::getVisibleRange, 0);
        }
        if (keyword != null && !keyword.isEmpty()) {
            wrapper.and(w -> w.like(Content::getTitle, keyword)
                    .or().like(Content::getContentText, keyword));
        }
        if (searchDuration != null && searchDuration > 0) {
            LocalDateTime since = LocalDateTime.now().minus(searchDuration, ChronoUnit.DAYS);
            wrapper.ge(Content::getCreateTime, since);
        }
        wrapper.orderByDesc(Content::getUpNum);
        return contentService.page(new Page<>(pageNum, pageSize), wrapper);
    }

    @Override
    public List<Map<String, Object>> searchUser(String keyword) {
        // P1-3: 按昵称模糊搜人 — 仅返回公开字段，排除封禁用户
        if (keyword == null || keyword.trim().isEmpty()) {
            return List.of();
        }
        String kw = keyword.trim();
        if (kw.length() > 30) {
            kw = kw.substring(0, 30);
        }
        List<com.feige.service.domain.user.entity.User> users = userMapper.selectList(
                new LambdaQueryWrapper<com.feige.service.domain.user.entity.User>()
                        .like(com.feige.service.domain.user.entity.User::getNickName, kw)
                        .eq(com.feige.service.domain.user.entity.User::getUserState, 0)
                        .last("LIMIT 20"));
        List<Map<String, Object>> result = new ArrayList<>(users.size());
        for (com.feige.service.domain.user.entity.User u : users) {
            Map<String, Object> row = new HashMap<>();
            row.put("userId", u.getUserId());
            row.put("nickName", u.getNickName());
            row.put("headimgUrl", u.getHeadimgUrl());
            row.put("scores", u.getScores());
            result.add(row);
        }
        return result;
    }
}
