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
    private final com.feige.service.domain.user.service.UserService userService; // P1-3: 用户搜索（TECH-DEBT-004: 经 user 域门面，禁止直接依赖 UserMapper）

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
                    // 性能审计 A-P1-3/第6项: ES 命中整页时不再回退 MySQL LIKE count（title+
                    // contentText TEXT 大列全表扫描）。EsSearchService 接口只返回 List 无 total，
                    // 改为可估计 total: (pageNum-1)*pageSize + 本页条数 + 1，语义为"至少还有下一页"；
                    // 若实际无更多页，下一页返回空由前端 hasMore 自然终止。
                    if (visibleResults.size() < pageSize) {
                        // 返回结果少于页面大小，说明是最后一页，total可直接计算
                        result.put("total", (long) (pageNum - 1) * pageSize + visibleResults.size());
                    } else {
                        result.put("total", (long) (pageNum - 1) * pageSize + visibleResults.size() + 1);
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
     * 性能审计 A-P1-3/第6项: LIKE 命中 title + contentText(TEXT 大列)，前缀通配必全表扫，
     * 且 searchCount=true 时每页都要跑一次同样的 COUNT — total 缓存 60s，
     * 命中时 Page searchCount=false 只取记录不发 COUNT。
     */
    private Page<Content> mysqlSearch(String keyword, int schoolId, int pageNum, int pageSize,
                                       Integer searchDuration) {
        log.info("MySQL搜索(降级): keyword={}, schoolId={}", keyword, schoolId);

        String viewer = com.feige.common.security.SecurityUtils.getCurrentUserId();
        String totalKey = mysqlSearchTotalCacheKey(keyword, schoolId, searchDuration, viewer);
        try {
            String cachedTotal = redisTemplate.opsForValue().get(totalKey);
            if (cachedTotal != null && !cachedTotal.isEmpty()) {
                LambdaQueryWrapper<Content> wrapper = buildMysqlSearchWrapper(keyword, schoolId, searchDuration, viewer);
                Page<Content> cachedResult = contentService.page(new Page<>(pageNum, pageSize, false), wrapper);
                cachedResult.setTotal(Long.parseLong(cachedTotal));
                return cachedResult;
            }
        } catch (Exception e) {
            log.warn("读取搜索total缓存失败: {}", e.getMessage());
        }

        LambdaQueryWrapper<Content> wrapper = buildMysqlSearchWrapper(keyword, schoolId, searchDuration, viewer);
        Page<Content> mysqlResult = contentService.page(new Page<>(pageNum, pageSize), wrapper);
        try {
            redisTemplate.opsForValue().set(totalKey, String.valueOf(mysqlResult.getTotal()),
                    java.time.Duration.ofSeconds(60));
        } catch (Exception e) {
            log.warn("写入搜索total缓存失败: {}", e.getMessage());
        }
        return mysqlResult;
    }

    /** 降级 LIKE 搜索的统一查询条件（BUG-4: 按查看者可见范围过滤） */
    private LambdaQueryWrapper<Content> buildMysqlSearchWrapper(String keyword, int schoolId, Integer searchDuration,
                                                                String viewer) {
        LambdaQueryWrapper<Content> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Content::getSchoolId, schoolId);
        wrapper.eq(Content::getContentState, 0);
        // BUG-4 修复: 降级查询此前只过滤 schoolId+contentState，从未过滤 visibleRange，
        // "仅自己可见"帖可被检索到。查看者身份以 JWT 为准（客户端 userId 参数形同虚设，忽略之）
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
        return wrapper;
    }

    /** 降级搜索 total 缓存键（维度: schoolId + viewer 可见范围口径 + duration + 关键词摘要） */
    private String mysqlSearchTotalCacheKey(String keyword, int schoolId, Integer searchDuration, String viewer) {
        String kwDigest = org.springframework.util.DigestUtils.md5DigestAsHex(
                (keyword == null ? "" : keyword).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return "search:mysql:total:" + schoolId + ":" + (viewer != null ? viewer : "anon")
                + ":" + (searchDuration != null ? searchDuration : 0) + ":" + kwDigest;
    }

    @Override
    public List<Map<String, Object>> searchUser(String keyword) {
        // P1-3: 按昵称模糊搜人 — TECH-DEBT-004: 改经 UserService 门面查询（修复跨限界上下文依赖），
        // 门面仅返回公开字段（userId/nickName/headimgUrl/scores），排除封禁用户
        List<com.feige.service.domain.user.service.UserService.UserBrief> users =
                userService.searchByNickname(keyword, 20);
        List<Map<String, Object>> result = new ArrayList<>(users.size());
        for (com.feige.service.domain.user.service.UserService.UserBrief u : users) {
            Map<String, Object> row = new HashMap<>();
            row.put("userId", u.userId());
            row.put("nickName", u.nickName());
            row.put("headimgUrl", u.headimgUrl());
            row.put("scores", u.scores());
            result.add(row);
        }
        return result;
    }
}
