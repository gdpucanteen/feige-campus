package com.feige.web.controller;

import com.feige.common.enums.ContentState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.user.entity.School;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.HotPostService;
import com.feige.service.domain.content.service.PlateModeratorService;
import com.feige.service.domain.content.service.PlateService;
import com.feige.service.domain.user.service.SchoolService;
import com.feige.web.dto.content.ContentMediaUrlsValidator;
import com.feige.web.dto.content.ContentPublishDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.feige.web.security.RateLimit;
import com.feige.web.security.PublicApi;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.List;

/**
 * 帖子控制器 — 迁移自原始 ContentController
 * 迁移变更：@Api→@Tag, @ApiOperation→@Operation, javax→jakarta
 * 原始路径: /content/* → 新路径: /v1/content/*
 */
@Slf4j
@RestController
@RequestMapping("/v1/content")
@RequiredArgsConstructor
@Tag(name = "帖子管理", description = "帖子发布/查询/搜索/删除")
public class ContentController {

    // P0修复: 热帖逻辑下沉到HotPostService，不再直注Mapper
    private final ContentService contentService;
    private final SchoolService schoolService;
    private final PlateService plateService;
    private final HotPostService hotPostService;
    private final StringRedisTemplate redisTemplate;
    private final PlateModeratorService plateModeratorService; // P2-16: 版主权限校验
    // P1-5: 每日任务进度埋点 — 可缺省依赖
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.social.service.TaskProgressService taskProgressService;

    @Operation(summary = "发布帖子")
    @PostMapping("/publish")
    @RateLimit(key = "user", limit = 3, window = 300, name = "publish")
    public CommonResult<Content> publish(@Valid @RequestBody ContentPublishDTO dto, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // V6-R2-1: contentUrl 是"JSON 图片数组/视频 URL/空串"的复合媒体语义，
        // 原 @Pattern 无法表达，结构化校验（逐元素 http(s) 白名单、张数/长度上限）在此执行
        String contentUrlViolation = ContentMediaUrlsValidator.validate(dto.getContentUrl());
        if (contentUrlViolation != null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, contentUrlViolation);
        }
        // S5修复: 使用DTO防止Mass Assignment，敏感字段服务端赋值
        Content content = new Content();
        content.setTitle(dto.getTitle());
        content.setContentText(dto.getContentText());
        content.setContentUrl(dto.getContentUrl());
        content.setPlace(dto.getPlace());
        content.setPlateId(dto.getPlateId());
        content.setContentType(dto.getContentType() != null ? dto.getContentType() : 0);
        // P2-14: 匿名/树洞模式 — isAnonymous=true 时覆盖 contentType=2
        if (Boolean.TRUE.equals(dto.getIsAnonymous())) {
            content.setContentType(2); // 2=匿名帖
        }
        content.setVisibleRange(dto.getVisibleRange() != null ? dto.getVisibleRange() : 0);
        content.setNoComment(dto.getNoComment() != null ? dto.getNoComment() : 0);
        content.setAlumniOnly(dto.getAlumniOnly() != null ? dto.getAlumniOnly() : 0);
        content.setHaveReward(dto.getHaveReward() != null ? dto.getHaveReward() : 0);
        content.setVoteId(dto.getVoteId());
        // BUG-P2-21: 结构化媒体字段
        content.setMediaUrls(dto.getMediaUrls());
        content.setMediaType(dto.getMediaType() != null ? dto.getMediaType() : 0);
        // BUG-P2-5: 话题标签
        content.setTopicTags(dto.getTopicTags());
        // 服务端强制赋值，客户端不可控
        content.setUserId(userId);
        content.setContentState(0); // 正常状态
        // C1修复: schoolId 从JWT令牌获取并强制覆盖，防止跨校发帖
        Object schoolIdObj = request.getAttribute("schoolId");
        if (schoolIdObj != null) {
            Integer schoolId = RequestAttributes.schoolIdInt(schoolIdObj);
            if (schoolId != null) content.setSchoolId(schoolId);
        }
        Content result = contentService.publishContent(content);
        return CommonResult.ok(result, "发帖成功");
    }

    @Operation(summary = "获取首页帖子列表")
    @GetMapping("/home")
    @PublicApi
    @RateLimit(key = "ip", limit = 60, window = 60, name = "home-content")
    public CommonResult<PageResult<Content>> getHomeContents(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(defaultValue = "") String plateId,
            @RequestParam(defaultValue = "") String requestType,
            @RequestParam(defaultValue = "-1") int contentType,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) Integer targetSchoolId,
            HttpServletRequest request
    ) {
        // DATA-002/PERF-005: schoolId 从 JWT 获取，移除客户端参数
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);

        // P0-3: 跨校广场 — 登录用户可浏览指定学校的公开内容。
        // 仅 requestType=cross 时接受客户端 targetSchoolId（目标学校）；其余场景维持 JWT 锁定，防止越权。
        if ("cross".equals(requestType)) {
            int resolvedTargetSchoolId = (targetSchoolId != null && targetSchoolId > 0)
                    ? targetSchoolId : RequestAttributes.schoolIdOrZero(jwtSchoolId);
            String crossUserId = (String) request.getAttribute("userId");
            var crossPage = contentService.getCrossContents(page, pageSize, resolvedTargetSchoolId, plateId, contentType, crossUserId);
            return CommonResult.ok(PageResult.from(crossPage));
        }

        // P1-7: 关注流需要从 JWT 获取 userId
        String jwtUserId = (String) request.getAttribute("userId");
        if (jwtUserId != null && (userId == null || userId.isEmpty())) {
            userId = jwtUserId;
        }

        // J2/SEC-M04/性能审计 A-P1-1: Redis 缓存 — 首页第一页 hot/recommend 缓存 60 秒
        // （缓存实际数据而非标记）。hot/recommend 为 DB 内表达式排序（全表逐行计算 + filesort，
        // 无法走任何索引），此前仅 hot 有缓存、recommend（首页默认 tab）无任何缓存；
        // 现按 (requestType, schoolId, pageSize) 分桶缓存。匿名 recommend 的 RAND(seed=42)
        // 本就与用户无关，登录用户（userId != null）不缓存以保留按用户打散的语义。
        // V10-1(P1)修复: 缓存键 homeCacheKey 只含 (requestType, schoolId, pageSize) 三个维度，
        // 而 plateId/contentType 也是服务端过滤参数——若带维度请求同样读写该键，公共端点可用
        // `?contentType=2` / `?plateId=x` 把"过滤子集"结果写进默认首页的键，投毒全校匿名首页 60s。
        // 处置（收敛键空间而非扩键）: 仅"默认首页形态"（不带 plateId 且 contentType=-1）读写缓存，
        // 带任一维度的请求一律直查 DB，杜绝投毒面且键数量不随维度膨胀。
        boolean defaultHomeShape = (plateId == null || plateId.isEmpty()) && contentType == -1;
        boolean homeCacheable = defaultHomeShape && page == 1 && userId == null
                && ("hot".equals(requestType) || "recommend".equals(requestType));
        if (homeCacheable) {
            String cacheKey = homeCacheKey(requestType, schoolId, pageSize);
            try {
                String cached = redisTemplate.opsForValue().get(cacheKey);
                if (cached != null && !cached.equals("1")) {
                    log.debug("命中首页列表缓存: {}", cacheKey);
                    // SEC-M04修复: 直接返回缓存的数据，不再查 DB
                    PageResult<Content> cachedResult = CACHE_MAPPER
                            .readValue(cached, new com.fasterxml.jackson.core.type.TypeReference<PageResult<Content>>() {});
                    return CommonResult.ok(cachedResult);
                }
            } catch (Exception e) {
                log.warn("读取首页缓存失败: {}", e.getMessage());
            }
        }

        var p = contentService.getHomeContents(page, pageSize, schoolId, plateId, requestType, contentType, userId);
        PageResult<Content> result = PageResult.from(p);

        // 写入缓存 — 空结果（仅默认形态才会走到这里）写 30s 短 TTL 负缓存，避免无帖新校的匿名首页
        // 每次都打穿主库全表表达式排序（V10-8 空值穿透小尾巴）。
        if (homeCacheable && result.getList() != null) {
            try {
                String cacheKey = homeCacheKey(requestType, schoolId, pageSize);
                String json = CACHE_MAPPER.writeValueAsString(result);
                Duration ttl = result.getList().isEmpty() ? Duration.ofSeconds(30) : Duration.ofSeconds(60);
                redisTemplate.opsForValue().set(cacheKey, json, ttl);
            } catch (Exception e) {
                log.warn("写入首页缓存失败: {}", e.getMessage());
            }
        }

        return CommonResult.ok(result);
    }

    /** 首页 hot/recommend 第一页缓存键（按 requestType/schoolId/pageSize 分桶，TTL 60s） */
    private String homeCacheKey(String requestType, int schoolId, int pageSize) {
        return "content:home:" + requestType + ":" + schoolId + ":" + pageSize;
    }

    /**
     * V10-1 伴随修复: 缓存序列化复用同一 ObjectMapper 并注册 classpath 模块（jsr310 等）。
     * 此前读写各自 new JsonMapper.builder().build()（无 JavaTimeModule），而 Content 的
     * createTime/updateTime 是 LocalDateTime——真实 DB 行序列化必抛 InvalidDefinitionException
     * 且被 catch 吞掉，60s 缓存实际从未写入成功。静态单例避免每请求重建 mapper。
     */
    private static final com.fasterxml.jackson.databind.ObjectMapper CACHE_MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper()
                    .findAndRegisterModules()
                    .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Operation(summary = "获取帖子详情")
    @GetMapping("/{contentId}")
    public CommonResult<Content> getContentById(@PathVariable String contentId,
                                                 HttpServletRequest request) {
        // BUG-P2-13: 从JWT获取userId，用于查询当前用户的点赞/收藏状态
        String userId = (String) request.getAttribute("userId");
        // 修复Bug#31: 返回null时前端无法区分"不存在"和"正常null"，应抛404
        Content content = contentService.getContentById(contentId, userId);
        if (content == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在或已被删除");
        }
        return CommonResult.ok(content);
    }

    @Operation(summary = "时光机/精选热帖")
    @GetMapping("/history")
    public CommonResult<PageResult<Content>> getHistoryContents(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(defaultValue = "") String requestType,
            @RequestParam(defaultValue = "-1") int contentType,
            @RequestParam(defaultValue = "0") int duration,
            @RequestParam(required = false) String userId,
            HttpServletRequest request
    ) {
        // DATA-002/PERF-005: schoolId 从 JWT 获取，移除客户端参数
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
        var p = contentService.getHistoryContents(page, pageSize, schoolId, requestType, contentType, duration, userId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "搜索帖子")
    @GetMapping("/search")
    public CommonResult<PageResult<Content>> searchContents(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam String keyword,
            @RequestParam(defaultValue = "-1") int contentType,
            @RequestParam(required = false) String userId,
            HttpServletRequest request
    ) {
        // SVC-CONTENT-CTRL-05修复: 限制 keyword 最大长度为 50 字符，防止超长 LIKE 查询性能问题
        if (keyword != null && keyword.length() > 50) {
            keyword = keyword.substring(0, 50);
        }
        // DATA-002/PERF-005: schoolId 从 JWT 获取，移除客户端参数
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
        var p = contentService.searchContents(page, pageSize, schoolId, keyword, contentType, userId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "获取用户发布的帖子")
    @GetMapping("/user/{targetUserId}")
    public CommonResult<PageResult<Content>> getUserContents(
            @PathVariable String targetUserId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer schoolId,
            HttpServletRequest request
    ) {
        // SVC-CONTENT-CTRL-02 修复: schoolId 从 JWT 强制获取，防止 schoolId=-1 绕过跨校校验
        Object jwtSchoolId = request.getAttribute("schoolId");
        int resolvedSchoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
        // 如果客户端传入了 schoolId，校验与 JWT 一致性
        if (schoolId != null && schoolId > 0 && schoolId != resolvedSchoolId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }
        var p = contentService.getUserContents(page, pageSize, targetUserId, resolvedSchoolId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "删除帖子（仅发布者）")
    @DeleteMapping("/{contentId}")
    public CommonResult<Void> deleteContent(@PathVariable String contentId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        contentService.deleteContent(contentId, userId);
        return CommonResult.ok();
    }

    @Operation(summary = "更新帖子状态（管理员）")
    @PutMapping("/{contentId}/state")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> updateState(
            @PathVariable String contentId,
            @RequestParam int state,
            HttpServletRequest request
    ) {
        // 12.3修复: 校验state合法值 — 仅允许管理员设置为正常/折叠/下架
        if (state != ContentState.NORMAL.getCode()
                && state != ContentState.FOLDED.getCode()
                && state != ContentState.TAKEN_DOWN.getCode()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "非法的帖子状态值");
        }
        contentService.updateContentState(contentId, state);
        return CommonResult.ok();
    }

    @Operation(summary = "点赞/取消点赞帖子")
    @PostMapping("/{contentId}/like")
    @RateLimit(key = "user", limit = 30, window = 60, name = "like-content")
    public CommonResult<Void> likeContent(@PathVariable String contentId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        contentService.likeContent(contentId, userId);
        return CommonResult.ok();
    }

    // 修复Bug#56: 添加收藏端点，前端需要调用后端API持久化收藏状态
    @Operation(summary = "收藏/取消收藏帖子")
    @PostMapping("/{contentId}/collect")
    @RateLimit(key = "user", limit = 30, window = 60, name = "collect-content")
    public CommonResult<Boolean> collectContent(@PathVariable String contentId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        boolean collected = contentService.toggleCollect(contentId, userId);
        return CommonResult.ok(collected);
    }

    // B2修复: 添加收藏状态检查端点，与点赞状态检查分离
    @Operation(summary = "检查是否已收藏帖子")
    @GetMapping("/{contentId}/check-collect")
    public CommonResult<Boolean> checkCollect(@PathVariable String contentId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(contentService.isCollected(contentId, userId));
    }

    // ============ 热帖推荐 (审查#0-3) ============

    @Operation(summary = "获取热帖推荐(去重)")
    @GetMapping("/hot-post")
    public CommonResult<Content> getHotPost(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // 修复: 公开接口userId可能为null，避免null传入查询条件
        if (userId == null) {
            return CommonResult.ok(null);
        }
        // DATA-002/PERF-005: schoolId 从 JWT 获取，移除客户端参数
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);

        // P0修复: 热帖逻辑下沉到HotPostService
        Content content = hotPostService.getHotPost(schoolId, userId);
        return CommonResult.ok(content);
    }

    @Operation(summary = "[Admin] 添加热帖到热帖库")
    @PostMapping("/hot-post/{contentId}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> addHotPost(
            @PathVariable String contentId,
            @RequestParam int schoolId,
            @RequestParam(defaultValue = "1") int weight) {
        // P0修复: 添加热帖逻辑下沉到HotPostService
        hotPostService.addHotPost(contentId, schoolId, weight);
        return CommonResult.ok(null, "已添加到热帖库");
    }

    @Operation(summary = "[Admin] 热帖库列表(含帖子信息)")
    @GetMapping("/hot-post/library")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<?> getHotPostLibrary(HttpServletRequest request) {
        // P0-9: 管理端热帖库列表
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
        return CommonResult.ok(hotPostService.getHotPostLibraryDetail(schoolId));
    }

    @Operation(summary = "[Admin] 上/下架热帖")
    @PutMapping("/hot-post/{id}/active")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> setHotPostActive(
            @PathVariable String id,
            @RequestParam boolean active) {
        // P0-9: 热帖软删除
        hotPostService.setHotPostActive(id, active);
        return CommonResult.ok();
    }

    // ============ 话题/标签相关 (BUG-P2-5) ============

    // P1-6: 获取置顶帖子列表
    @Operation(summary = "获取置顶帖子列表")
    @GetMapping("/top")
    public CommonResult<List<Content>> getTopContents(
            @RequestParam(required = false) String plateId,
            HttpServletRequest request
    ) {
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
        return CommonResult.ok(contentService.getTopContents(schoolId, plateId));
    }

    @Operation(summary = "按话题标签搜索帖子")
    @GetMapping("/topic")
    @RateLimit(key = "ip", limit = 10, window = 60, name = "topic_search")
    public CommonResult<PageResult<Content>> searchByTopic(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam String tag,
            HttpServletRequest request
    ) {
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
        var p = contentService.searchByTopicTag(page, pageSize, schoolId, tag);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "获取热门话题标签")
    @GetMapping("/hot-topics")
    public CommonResult<List<String>> getHotTopics(
            @RequestParam(defaultValue = "10") int limit,
            HttpServletRequest request
    ) {
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);

        // J2: Redis 缓存热门话题（5分钟过期）
        String cacheKey = "content:hot-topics:" + schoolId + ":" + limit;
        try {
            String cached = redisTemplate.opsForValue().get(cacheKey);
            if (cached != null && !cached.isEmpty()) {
                return CommonResult.ok(List.of(cached.split("\\|")));
            }
        } catch (Exception e) {
            log.warn("读取热门话题缓存失败: {}", e.getMessage());
        }

        List<String> topics = contentService.getHotTopicTags(schoolId, limit);

        // 写入缓存
        if (topics != null && !topics.isEmpty()) {
            try {
                redisTemplate.opsForValue().set(cacheKey, String.join("|", topics), Duration.ofMinutes(5));
            } catch (Exception e) {
                log.warn("写入热门话题缓存失败: {}", e.getMessage());
            }
        }

        return CommonResult.ok(topics);
    }

    // ============ 学校相关 ============
    @Operation(summary = "获取学校列表")
    @GetMapping("/schools")
    @PublicApi
    public CommonResult<List<School>> getSchoolList(@RequestParam(required = false) String appId) {
        List<School> schools = schoolService.getSchoolList(appId);
        if (schools != null) schools.forEach(school -> school.setAppSecret(null));
        return CommonResult.ok(schools);
    }

    @Operation(summary = "搜索学校")
    @GetMapping("/schools/search")
    public CommonResult<List<School>> searchSchool(
            @RequestParam(required = false) String appId,
            @RequestParam String keyword
    ) {
        List<School> schools = schoolService.searchSchool(appId, keyword);
        if (schools != null) schools.forEach(school -> school.setAppSecret(null));
        return CommonResult.ok(schools);
    }

    // ============ 板块相关 ============
    @Operation(summary = "获取板块列表")
    @GetMapping("/plates")
    @PublicApi
    public CommonResult<List<Plate>> getPlateList(
            @RequestParam(defaultValue = "0") int cateId,
            HttpServletRequest request
    ) {
        // SEC修复: schoolId 从 JWT 获取，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
        List<Plate> plates = plateService.getPlateList(schoolId, cateId);
        // 收尾修复(r02 BUG-33): 回填当前用户 joined 字段（对齐小程序 PlateGridBlock res.joined===true）；
        // @PublicApi 接口未登录时 userId 为 null，全部标记未关注
        String userId = (String) request.getAttribute("userId");
        fillJoinedFlag(plates, userId);
        return CommonResult.ok(plates);
    }

    @Operation(summary = "获取板块详情")
    @GetMapping("/plates/{plateId}")
    public CommonResult<Plate> getPlateInfo(
            @PathVariable String plateId,
            HttpServletRequest request
    ) {
        Plate plate = plateService.getPlateInfo(plateId);
        // SEC-L10 修复: 从 JWT 获取 userId，而非客户端传参，防止探测他人关注状态
        String userId = (String) request.getAttribute("userId");
        boolean joined = userId != null && plateService.isJoin(plateId, userId);
        // 收尾修复(r02 BUG-33): joined 此前计算后未放进返回值（前端恒 undefined），现回填实体瞬态字段
        if (plate != null) {
            plate.setJoined(joined);
        }
        return CommonResult.ok(plate);
    }

    /** 收尾修复(r02 BUG-33): 列表批量回填 joined 字段（查 bbs_userplate，一次 IN 查询） */
    private void fillJoinedFlag(List<Plate> plates, String userId) {
        if (plates == null || plates.isEmpty()) {
            return;
        }
        if (userId == null) {
            plates.forEach(p -> p.setJoined(false));
            return;
        }
        var joinedIds = plateService.getJoinedPlateIds(userId,
                plates.stream().map(Plate::getPlateId).collect(java.util.stream.Collectors.toSet()));
        plates.forEach(p -> p.setJoined(joinedIds.contains(p.getPlateId())));
    }

    @Operation(summary = "关注/取消关注板块")
    @PostMapping("/plates/{plateId}/join")
    public CommonResult<Boolean> toggleJoinPlate(@PathVariable String plateId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        boolean joined = plateService.toggleJoin(plateId, userId);
        return CommonResult.ok(joined, joined ? "关注成功" : "取消关注成功");
    }

    // ============ 收藏/点赞列表 ============
    @Operation(summary = "获取用户收藏列表")
    @GetMapping("/my-collects")
    public CommonResult<PageResult<Content>> getMyCollects(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(PageResult.from(contentService.getCollectList(userId, page, pageSize)));
    }

    @Operation(summary = "获取用户点赞列表")
    @GetMapping("/my-likes")
    public CommonResult<PageResult<Content>> getMyLikes(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(PageResult.from(contentService.getLikeList(userId, page, pageSize)));
    }

    // ============ P2-16: 版主操作端点 ============

    @Operation(summary = "[版主] 删除帖子")
    @DeleteMapping("/{contentId}/moderate-delete")
    public CommonResult<Void> moderateDelete(
            @PathVariable String contentId,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Content content = contentService.getContentDetail(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        // 版主权限校验：必须是帖子所属板块的版主
        if (!plateModeratorService.canManageContent(userId, content)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无版主权限");
        }
        // 收尾9修复: 改调 deleteContentByModerator（跳过"调用者=帖主"校验，
        // 版主 ≠ 帖主时原 deleteContent 必然 403，版主删除端点形同虚设）
        contentService.deleteContentByModerator(contentId, userId);
        return CommonResult.ok(null, "帖子已删除");
    }

    @Operation(summary = "[版主] 置顶/取消置顶")
    @PutMapping("/{contentId}/moderate-top")
    public CommonResult<Void> moderateToggleTop(
            @PathVariable String contentId,
            @RequestParam boolean isTop,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Content content = contentService.getContentDetail(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        if (!plateModeratorService.canManageContent(userId, content)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无版主权限");
        }
        contentService.toggleTop(contentId, isTop);
        return CommonResult.ok(null, isTop ? "已置顶" : "已取消置顶");
    }

    @Operation(summary = "[版主] 加精/取消加精")
    @PutMapping("/{contentId}/moderate-special")
    public CommonResult<Void> moderateToggleSpecial(
            @PathVariable String contentId,
            @RequestParam boolean isSpecial,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Content content = contentService.getContentDetail(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        if (!plateModeratorService.canManageContent(userId, content)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无版主权限");
        }
        contentService.toggleSpecial(contentId, isSpecial);
        return CommonResult.ok(null, isSpecial ? "已加精" : "已取消加精");
    }

    @Operation(summary = "[版主] 折叠帖子")
    @PutMapping("/{contentId}/moderate-fold")
    public CommonResult<Void> moderateFold(
            @PathVariable String contentId,
            @RequestParam(required = false) String reason,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Content content = contentService.getContentDetail(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        if (!plateModeratorService.canManageContent(userId, content)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无版主权限");
        }
        contentService.foldContent(contentId, userId, reason != null ? reason : "版主折叠");
        return CommonResult.ok(null, "帖子已折叠");
    }

    @Operation(summary = "检查版主权限")
    @GetMapping("/{contentId}/moderator-check")
    public CommonResult<Boolean> checkModerator(
            @PathVariable String contentId,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Content content = contentService.getContentDetail(contentId);
        if (content == null) {
            return CommonResult.ok(false);
        }
        return CommonResult.ok(plateModeratorService.canManageContent(userId, content));
    }

    // ============ P3-20: 已解决标记 ============

    @Operation(summary = "标记帖子为已解决/取消标记")
    @PutMapping("/{contentId}/solved")
    @RateLimit(key = "user", limit = RateLimit.RELAXED_LIMIT, window = RateLimit.RELAXED_WINDOW, name = "toggle-solved")
    public CommonResult<Void> toggleSolved(
            @PathVariable String contentId,
            @RequestParam boolean solved,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        contentService.toggleSolved(contentId, userId, solved);
        return CommonResult.ok(null, solved ? "已标记为已解决" : "已取消标记");
    }

    // ============ P3-19: 转发 ============

    @Operation(summary = "记录转发行为（转发数+1）")
    @PostMapping("/{contentId}/forward")
    @RateLimit(key = "ip", limit = RateLimit.RELAXED_LIMIT, window = RateLimit.RELAXED_WINDOW, name = "forward")
    public CommonResult<Void> forward(
            @PathVariable String contentId,
            jakarta.servlet.http.HttpServletRequest request) {
        contentService.incrementForward(contentId);
        // P1-5: 每日任务埋点 — 分享任务
        String taskUserId = (String) request.getAttribute("userId");
        if (taskUserId != null && taskProgressService != null) {
            taskProgressService.track(taskUserId, com.feige.service.domain.social.service.TaskProgressService.TASK_SHARE);
        }
        return CommonResult.ok(null);
    }

    // ============ P3-20: 已解决帖子列表（知识库） ============

    @Operation(summary = "获取已解决帖子列表")
    @GetMapping("/solved")
    @RateLimit(key = "ip", limit = RateLimit.RELAXED_LIMIT, window = RateLimit.RELAXED_WINDOW, name = "solved-list")
    public CommonResult<PageResult<Content>> getSolvedContents(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request) {
        // SEC修复: schoolId 从 JWT 获取，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
        var p = contentService.getSolvedContents(page, pageSize, schoolId);
        return CommonResult.ok(PageResult.from(p));
    }

    // ============ P3-21: 话题详情 ============

    @Operation(summary = "获取话题详情")
    @GetMapping("/topics/{tag}")
    @RateLimit(key = "ip", limit = RateLimit.RELAXED_LIMIT, window = RateLimit.RELAXED_WINDOW, name = "topic-detail")
    public CommonResult<java.util.Map<String, Object>> getTopicDetail(
            @PathVariable String tag,
            HttpServletRequest request) {
        // SEC修复: schoolId 从 JWT 获取，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
        return CommonResult.ok(contentService.getTopicDetail(tag, schoolId));
    }
}
