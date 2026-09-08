package com.feige.service.domain.course.service.impl;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.config.EduSystemProperties;
import com.feige.service.domain.course.service.CourseImportService;
import com.feige.service.domain.course.service.EduSystemService;
import com.feige.service.domain.course.util.ZhengfangRsaEncryptor;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import jakarta.annotation.PostConstruct;

import java.time.Duration;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 教务系统导入服务实现
 *
 * 对接正方教务系统（经 WebVPN + CAS 单点登录）。整体流程:
 * 1. getCaptcha(): 访问登录入口 → 跟随 CAS/WebVPN 重定向到登录页 → 解析表单(execution/验证码) → 缓存会话Cookie
 * 2. loginAndImport(): 复用会话Cookie提交登录 → 跟随重定向完成认证 → 抓取课表API → 解析 → 复用 CourseImportService 入库
 *
 * 安全说明: 用户密码仅用于本次登录转发，不落库、不打日志。用户名(学号)在日志中脱敏处理。
 *
 * 注意: 各校 CAS/WebVPN 表单字段与验证码机制存在差异，本实现基于通用 CAS 流程，
 *       关键字段已通过 EduSystemProperties 配置化，并附带详细日志便于按真实环境微调。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EduSystemServiceImpl implements EduSystemService {

    /** Redis 会话存储 Key 前缀 (INFRA-010: 会话迁移至 Redis) */
    private static final String SESSION_KEY_PREFIX = "edu:session:";

    private final EduSystemProperties props;
    private final CourseImportService courseImportService;
    private final StringRedisTemplate redisTemplate;
    // INFRA-021修复: 注入Spring管理的ObjectMapper Bean(含JavaTimeModule等自定义配置), 不再new ObjectMapper()
    private final ObjectMapper objectMapper;

    private OkHttpClient baseClient;

    // SVC-CRS-05优化: 改为 @PostConstruct 初始化，消除每次调用 client() 的 synchronized 开销。
    @PostConstruct
    void initClient() {
        baseClient = new OkHttpClient.Builder()
                .connectTimeout(Duration.ofSeconds(props.getTimeoutSeconds()))
                .readTimeout(Duration.ofSeconds(props.getTimeoutSeconds()))
                .followRedirects(true)
                .followSslRedirects(true)
                .build();
    }

    // ==================== INFRA-010: 可序列化的 CookieJar ====================

    /**
     * 可序列化的 CookieJar 实现 — 替代 MemoryCookieJar，支持 Redis 序列化/反序列化。
     * 每个教务系统登录会话独立维护 Cookie，在「获取验证码」与「提交登录」之间保持会话。
     */
    private static class SessionCookieJar implements CookieJar {
        private final List<Cookie> cookies = new CopyOnWriteArrayList<>();

        @Override
        public void saveFromResponse(HttpUrl url, List<Cookie> newCookies) {
            for (Cookie nc : newCookies) {
                cookies.removeIf(c -> c.name().equals(nc.name())
                        && c.domain().equals(nc.domain())
                        && c.path().equals(nc.path()));
                cookies.add(nc);
            }
        }

        @Override
        public List<Cookie> loadForRequest(HttpUrl url) {
            List<Cookie> matched = new ArrayList<>();
            for (Cookie c : cookies) {
                if (c.matches(url)) {
                    matched.add(c);
                }
            }
            return matched;
        }

        /** 序列化为可 JSON 存储的 List<Map> */
        List<Map<String, Object>> toSerializable() {
            List<Map<String, Object>> result = new ArrayList<>();
            for (Cookie c : cookies) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", c.name());
                m.put("value", c.value());
                m.put("expiresAt", c.expiresAt());
                m.put("domain", c.domain());
                m.put("path", c.path());
                m.put("secure", c.secure());
                m.put("httpOnly", c.httpOnly());
                m.put("hostOnly", c.hostOnly());
                result.add(m);
            }
            return result;
        }

        /** 从 List<Map> 反序列化并重建 CookieJar */
        static SessionCookieJar fromSerializable(List<Map<String, Object>> data) {
            SessionCookieJar jar = new SessionCookieJar();
            if (data != null) {
                for (Map<String, Object> m : data) {
                    try {
                        Cookie.Builder builder = new Cookie.Builder()
                                .name((String) m.get("name"))
                                .value((String) m.get("value"))
                                .expiresAt(((Number) m.get("expiresAt")).longValue())
                                .path((String) m.get("path"));
                        boolean hostOnly = Boolean.TRUE.equals(m.get("hostOnly"));
                        if (hostOnly) {
                            builder.hostOnlyDomain((String) m.get("domain"));
                        } else {
                            builder.domain((String) m.get("domain"));
                        }
                        if (Boolean.TRUE.equals(m.get("secure"))) builder.secure();
                        if (Boolean.TRUE.equals(m.get("httpOnly"))) builder.httpOnly();
                        jar.cookies.add(builder.build());
                    } catch (Exception e) {
                        log.warn("教务系统 Cookie 反序列化失败，跳过: {}", e.getMessage());
                    }
                }
            }
            return jar;
        }
    }

    // ==================== 登录上下文 ====================

    /** 登录上下文 — 缓存验证码阶段的Cookie与表单信息（支持 Redis 序列化） */
    private static class LoginContext {
        SessionCookieJar cookieJar;
        String formAction;     // 登录表单提交地址(绝对URL)
        String execution;      // CAS execution token（可能为null）
        String csrftoken;      // 正方原生登录 csrftoken（可能为null）
        String finalLoginUrl;  // 跟随重定向后落地的登录页 URL
        String serviceBase;    // 推导出的服务基地址（用于拼公钥/课表接口）
        List<String> inputFields = new ArrayList<>(); // 登录页表单字段名（诊断用）
        boolean rsaHint;       // 登录页是否出现 RSA 公钥线索（诊断用）
        boolean hasCaptcha;
        long createTime;

        /** 序列化为 Map 用于 Redis JSON 存储 */
        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("formAction", formAction);
            m.put("execution", execution);
            m.put("csrftoken", csrftoken);
            m.put("finalLoginUrl", finalLoginUrl);
            m.put("serviceBase", serviceBase);
            m.put("inputFields", inputFields);
            m.put("rsaHint", rsaHint);
            m.put("hasCaptcha", hasCaptcha);
            m.put("createTime", createTime);
            m.put("cookies", cookieJar != null ? cookieJar.toSerializable() : null);
            return m;
        }

        /** 从 Map 反序列化 */
        static LoginContext fromMap(Map<String, Object> m) {
            LoginContext ctx = new LoginContext();
            ctx.formAction = (String) m.get("formAction");
            ctx.execution = (String) m.get("execution");
            ctx.csrftoken = (String) m.get("csrftoken");
            ctx.finalLoginUrl = (String) m.get("finalLoginUrl");
            ctx.serviceBase = (String) m.get("serviceBase");
            Object fields = m.get("inputFields");
            if (fields instanceof List) {
                ctx.inputFields = new ArrayList<>();
                for (Object o : (List<?>) fields) {
                    ctx.inputFields.add(String.valueOf(o));
                }
            }
            ctx.rsaHint = Boolean.TRUE.equals(m.get("rsaHint"));
            ctx.hasCaptcha = Boolean.TRUE.equals(m.get("hasCaptcha"));
            Object ct = m.get("createTime");
            if (ct instanceof Number) {
                ctx.createTime = ((Number) ct).longValue();
            }
            Object cookies = m.get("cookies");
            if (cookies instanceof List<?> cookiesList) {
                List<Map<String, Object>> cookieMaps = new ArrayList<>();
                for (Object o : cookiesList) {
                    if (o instanceof Map<?, ?> map) {
                        Map<String, Object> cookieMap = new LinkedHashMap<>();
                        for (Map.Entry<?, ?> entry : map.entrySet()) {
                            cookieMap.put(String.valueOf(entry.getKey()), entry.getValue());
                        }
                        cookieMaps.add(cookieMap);
                    }
                }
                ctx.cookieJar = SessionCookieJar.fromSerializable(cookieMaps);
            }
            return ctx;
        }
    }

    // ==================== Redis 会话存储 (INFRA-010) ====================

    /** 保存会话上下文到 Redis */
    private void saveSession(String sessionId, LoginContext ctx) {
        try {
            String key = SESSION_KEY_PREFIX + sessionId;
            String json = objectMapper.writeValueAsString(ctx.toMap());
            redisTemplate.opsForValue().set(key, json, Duration.ofSeconds(props.getSessionTtlSeconds()));
        } catch (Exception e) {
            log.warn("教务系统会话保存到Redis失败: {}", e.getMessage());
        }
    }

    /** 从 Redis 获取并删除会话上下文 */
    private LoginContext getAndRemoveSession(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            return null;
        }
        String key = SESSION_KEY_PREFIX + sessionId;
        try {
            String json = redisTemplate.opsForValue().get(key);
            if (json == null) {
                return null;
            }
            redisTemplate.delete(key);
            Map<String, Object> map = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
            return LoginContext.fromMap(map);
        } catch (Exception e) {
            log.warn("教务系统会话从Redis读取失败: {}", e.getMessage());
            return null;
        }
    }

    // ==================== 核心业务方法 ====================

    @Override
    public CaptchaResult getCaptcha() {
        if (!props.isEnabled()) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "教务系统导入功能未启用");
        }
        String sessionId = UUID.randomUUID().toString().replace("-", "");
        LoginContext ctx = new LoginContext();
        ctx.cookieJar = new SessionCookieJar();
        ctx.createTime = System.currentTimeMillis();

        OkHttpClient client = baseClient.newBuilder().cookieJar(ctx.cookieJar).build();
        try {
            // 1. 访问登录入口，跟随 CAS/WebVPN 重定向到真实登录页
            Request req = new Request.Builder().url(props.getLoginUrl())
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) feige-campus")
                    .get().build();
            try (Response resp = client.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) {
                    log.warn("教务系统登录页访问失败: code={}", resp.code());
                    throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "无法访问教务系统，请稍后重试");
                }
                String html = resp.body().string();
                String pageUrl = resp.request().url().toString();
                log.info("教务系统登录页加载成功, 最终URL={}", pageUrl);

                // 2. 解析登录表单 + 诊断信息
                Document doc = Jsoup.parse(html, pageUrl);
                parseLoginDiagnostics(doc, html, ctx, pageUrl);
                log.info("教务系统登录页诊断: finalUrl={}, formAction={}, fields={}, hasExecution={}, hasCsrf={}, encryptMode={}",
                        pageUrl, ctx.formAction, ctx.inputFields, ctx.execution != null,
                        ctx.csrftoken != null, props.getPasswordEncryptMode());

                // 3. 探测验证码
                Element captchaImg = doc.selectFirst("img[id*=captcha i], img[src*=captcha i], img[id*=yzm i], #captchaImg");
                if (captchaImg != null && captchaImg.hasAttr("src")) {
                    ctx.hasCaptcha = true;
                    String captchaBase64 = fetchCaptchaBase64(client, captchaImg.absUrl("src"));
                    // INFRA-010: 会话存储到 Redis（跨实例共享）
                    saveSession(sessionId, ctx);
                    return buildCaptchaResult(ctx, sessionId, true, captchaBase64);
                }
            }
            // 无验证码
            saveSession(sessionId, ctx);
            return buildCaptchaResult(ctx, sessionId, false, null);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("获取教务系统验证码异常", e);
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "获取验证码失败，请稍后重试");
        }
    }

    private String fetchCaptchaBase64(OkHttpClient client, String captchaUrl) {
        try {
            Request req = new Request.Builder().url(captchaUrl).get().build();
            try (Response resp = client.newCall(req).execute()) {
                if (resp.isSuccessful() && resp.body() != null) {
                    byte[] bytes = resp.body().bytes();
                    // SVC-EDU-04修复: 校验验证码图片大小，防止超大图片导致响应体过大
                    final int MAX_CAPTCHA_SIZE = 512 * 1024; // 512KB
                    if (bytes.length > MAX_CAPTCHA_SIZE) {
                        log.warn("验证码图片过大，跳过: size={}bytes, url={}", bytes.length, captchaUrl);
                        return null;
                    }
                    String contentType = resp.header("Content-Type", "image/jpeg");
                    String mime = contentType.contains("png") ? "image/png" : "image/jpeg";
                    return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
                }
            }
        } catch (Exception e) {
            log.warn("验证码图片获取失败: {}", e.getMessage());
        }
        return null;
    }

    /** 解析登录页表单结构与诊断信息（字段名/action/execution/csrftoken） */
    private void parseLoginDiagnostics(Document doc, String html, LoginContext ctx, String pageUrl) {
        ctx.finalLoginUrl = pageUrl;
        ctx.serviceBase = deriveServiceBase(pageUrl);

        Element form = doc.selectFirst("form");
        ctx.formAction = form != null && form.hasAttr("action") ? form.absUrl("action") : pageUrl;
        if (!StringUtils.hasText(ctx.formAction)) {
            ctx.formAction = pageUrl;
        }

        // 收集表单字段名（诊断用）
        for (Element input : doc.select("input[name]")) {
            String name = input.attr("name");
            if (StringUtils.hasText(name) && !ctx.inputFields.contains(name)) {
                ctx.inputFields.add(name);
            }
        }

        Element execEl = doc.selectFirst("input[name=execution]");
        ctx.execution = execEl != null ? execEl.val() : null;

        Element csrfEl = doc.selectFirst("input[name=csrftoken]");
        ctx.csrftoken = csrfEl != null ? csrfEl.val() : null;

        // RSA 线索探测（联调时用于判断是否需开启 rsa-zhengfang 模式）
        String lowerHtml = html == null ? "" : html.toLowerCase();
        ctx.rsaHint = lowerHtml.contains("getpublickey") || lowerHtml.contains("modulus")
                || lowerHtml.contains("rsa") || ctx.inputFields.contains("mm");
    }

    /** 组装验证码返回结果（含诊断字段） */
    private CaptchaResult buildCaptchaResult(LoginContext ctx, String sessionId, boolean hasCaptcha, String captchaBase64) {
        CaptchaResult result = new CaptchaResult();
        result.setSessionId(sessionId);
        result.setHasCaptcha(hasCaptcha);
        result.setCaptchaBase64(captchaBase64);
        result.setFinalLoginUrl(ctx.finalLoginUrl);
        result.setFormAction(ctx.formAction);
        result.setInputFields(ctx.inputFields);
        result.setHasExecution(ctx.execution != null);
        result.setRsaHint(ctx.rsaHint || isRsaMode());
        return result;
    }

    private boolean isRsaMode() {
        return "rsa-zhengfang".equalsIgnoreCase(props.getPasswordEncryptMode());
    }

    /**
     * 按加密模式构建登录表单。
     * <ul>
     *   <li>none（CAS）：username/password + _eventId + execution + captcha</li>
     *   <li>rsa-zhengfang：取公钥 RSA 加密密码 → yhm + mm + csrftoken (+ captcha)</li>
     * </ul>
     *
     * BUG-P2-35安全说明:
     * - CAS明文模式（none）下，用户密码以明文形式通过HTTP表单提交。
     *   此模式**必须依赖HTTPS传输层加密**来保护密码安全。
     *   若教务系统登录URL不是HTTPS（如 http://jwsys.xxx.edu.cn），密码将在网络中明文传输，
     *   存在中间人攻击风险。
     * - 推荐优先使用 rsa-zhengfang 模式，该模式下密码在客户端即被RSA公钥加密，
     *   即使HTTP传输被截获，攻击者也无法还原明文密码。
     * - 若教务系统支持RSA公钥接口（登录页包含 getPublicKey/modulus/RSA 线索），
     *   应在配置中将 passwordEncryptMode 设置为 rsa-zhengfang。
     */
    private FormBody buildLoginForm(LoginRequest req, LoginContext ctx, OkHttpClient client) throws Exception {
        FormBody.Builder form = new FormBody.Builder();
        // R07-BUG-10修复: 登录页表单为正方原生特征（含 mm 字段且无 password 字段）而配置为 none 时，
        // 自动切换 rsa-zhengfang 模式——既防止明文密码提交到不存在的字段，也消除明文传输面
        boolean useRsa = isRsaMode()
                || (ctx.inputFields != null && ctx.inputFields.contains("mm") && !ctx.inputFields.contains("password"));
        if (!isRsaMode() && useRsa) {
            log.info("检测到正方原生登录表单(mm字段且无password字段)，自动切换 rsa-zhengfang 加密模式");
        }
        if (useRsa) {
            // 正方原生 RSA 模式：先取公钥加密密码
            String[] key = fetchPublicKey(client, ctx.serviceBase);
            String encrypted = ZhengfangRsaEncryptor.encrypt(req.getPassword(), key[0], key[1]);
            form.add(props.getRsaUsernameField(), req.getUsername());
            form.add(props.getRsaPasswordField(), encrypted);
            if (StringUtils.hasText(ctx.csrftoken)) {
                form.add(props.getCsrfTokenField(), ctx.csrftoken);
            }
        } else {
            // CAS 明文模式
            // BUG-P2-35: 明文模式必须依赖HTTPS；R07-BUG-10修复: 默认不再仅告警，非 HTTPS 直接阻断（fail-fast），
            // 防止用户教务系统密码经 HTTP 明文转发被中间人/内网抓包截获
            String loginUrl = ctx.formAction != null ? ctx.formAction : props.getLoginUrl();
            if (!loginUrl.toLowerCase().startsWith("https://")) {
                if (!props.isAllowInsecure()) {
                    log.error("安全阻断: 教务系统登录地址非HTTPS({}), 已拒绝以明文模式提交密码。"
                            + "处理方式: 1) 将 edu-system.login-url 配置为HTTPS; 2) 或切换 passwordEncryptMode=rsa-zhengfang; "
                            + "3) 或在明确知悉风险的前提下显式配置 edu-system.allow-insecure=true", loginUrl);
                    throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE,
                            "教务系统登录地址非HTTPS，为保护账号密码已阻止明文登录，请联系管理员配置HTTPS或RSA加密模式");
                }
                log.warn("安全警告: 教务系统使用CAS明文密码模式但登录URL非HTTPS ({}), " +
                        "密码将在网络中明文传输（已通过 edu-system.allow-insecure 显式放行）", loginUrl);
            }
            // BUG-P2-35: 若登录页探测到RSA线索，推荐管理员切换到RSA模式
            if (ctx.rsaHint) {
                log.info("教务系统登录页检测到RSA公钥线索，建议在配置中将passwordEncryptMode设置为rsa-zhengfang以提高安全性");
            }
            form.add(props.getUsernameField(), req.getUsername());
            form.add(props.getPasswordField(), req.getPassword());
            form.add("_eventId", "submit");
            if (StringUtils.hasText(ctx.execution)) {
                form.add("execution", ctx.execution);
            }
        }
        if (ctx.hasCaptcha && StringUtils.hasText(req.getCaptcha())) {
            form.add(props.getCaptchaField(), req.getCaptcha());
        }
        return form.build();
    }

    /** 获取正方 RSA 公钥，返回 [modulus, exponent]（Base64） */
    private String[] fetchPublicKey(OkHttpClient client, String serviceBase) throws Exception {
        // SVC-CRS-06修复: 移除多余的 &_ 参数，只保留一个时间戳防缓存
        String url = serviceBase + props.getPublicKeyPath()
                + "?time=" + System.currentTimeMillis();
        Request req = new Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) feige-campus")
                .get().build();
        try (Response resp = client.newCall(req).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) {
                throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "获取教务系统公钥失败");
            }
            JsonNode node = objectMapper.readTree(resp.body().string());
            String modulus = node.path("modulus").asText(null);
            String exponent = node.path("exponent").asText(null);
            if (!StringUtils.hasText(modulus)) {
                throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "教务系统公钥格式异常");
            }
            return new String[]{modulus, exponent};
        }
    }

    @Override
    public List<Map<String, Object>> loginAndImport(LoginRequest req, String userId, Integer schoolId) {
        if (!props.isEnabled()) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "教务系统导入功能未启用");
        }
        if (!StringUtils.hasText(req.getUsername()) || !StringUtils.hasText(req.getPassword())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请输入教务系统账号和密码");
        }
        // INFRA-010: 从 Redis 获取会话上下文
        LoginContext ctx = getAndRemoveSession(req.getSessionId());
        if (ctx == null) {
            // BUG-P2-36修复: 会话过期后不再重建无验证码上下文，直接抛出异常
            // 旧代码会创建一个空的LoginContext并尝试登录，这绕过了验证码验证，存在安全风险
            log.warn("教务系统会话已过期: sessionId={}", req.getSessionId());
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "会话已过期，请重新获取验证码");
        }

        OkHttpClient client = baseClient.newBuilder().cookieJar(ctx.cookieJar).build();
        try {
            // 1. 构建登录表单（按加密模式分支：CAS 明文 / 正方 RSA）
            FormBody form = buildLoginForm(req, ctx, client);
            // INFRA-044: PII 日志脱敏 — 用户名(学号)不打明文日志
            log.info("教务系统登录提交: mode={}, formAction={}, username={}",
                    props.getPasswordEncryptMode(), ctx.formAction, maskPii(req.getUsername()));

            Request post = new Request.Builder()
                    .url(ctx.formAction)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) feige-campus")
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .post(form).build();

            String finalUrl;
            String body;
            try (Response resp = client.newCall(post).execute()) {
                finalUrl = resp.request().url().toString();
                body = resp.body() != null ? resp.body().string() : "";
            }
            log.info("教务系统登录提交完成, 最终URL={}", finalUrl);

            // 2. 校验登录结果
            checkLoginResult(finalUrl, body, ctx.hasCaptcha);

            // 3. 推导服务基地址（兼容 WebVPN 代理前缀）
            String serviceBase = deriveServiceBase(finalUrl);
            log.info("教务系统服务基地址={}", serviceBase);

            // 4. 抓取课表
            String xnm = StringUtils.hasText(req.getXnm()) ? req.getXnm() : defaultXnm();
            String xqm = StringUtils.hasText(req.getXqm()) ? req.getXqm() : defaultXqm();
            String courseJson = fetchCourseTable(client, serviceBase, xnm, xqm);

            // 5. 解析并导入
            List<Map<String, Object>> courses = parseCourses(courseJson);
            if (courses.isEmpty()) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "未查询到该学期的课程，请确认学年学期是否正确");
            }
            String importJson = objectMapper.writeValueAsString(courses);
            courseImportService.importFromJson(importJson, userId, schoolId);
            log.info("教务系统课表导入成功: userId={}, xnm={}, xqm={}, count={}", userId, xnm, xqm, courses.size());
            return courseImportService.getUserCourses(userId);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("教务系统登录导入异常", e);
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "教务系统导入失败，请稍后重试");
        }
    }

    // ==================== INFRA-044: PII 脱敏 ====================

    /**
     * PII 脱敏：保留前2位，其余用 * 替代。
     * 例: "2024001" → "20*****"
     */
    private String maskPii(String value) {
        if (!StringUtils.hasText(value) || value.length() <= 2) {
            return "***";
        }
        StringBuilder sb = new StringBuilder(value.substring(0, 2));
        for (int i = 2; i < value.length(); i++) {
            sb.append('*');
        }
        return sb.toString();
    }

    // ==================== INFRA-037: 定时清理过期会话 ====================

    /**
     * BUG-P3-14修复: 方法重命名 — 原 cleanExpiredSessions 名称具有误导性。
     * 实际上会话已迁移至 Redis（INFRA-010），Redis TTL 自动管理过期，
     * 此方法仅作为监控用途，记录当前活跃会话数量，不做真正的清理操作。
     */
@Scheduled(fixedRate = 300_000) // 每5分钟执行一次
public void logActiveSessionCount() {
try {
// SVC-EDU-01修复: 使用 SCAN 替代 KEYS，避免阻塞 Redis
int count = 0;
try (var cursor = redisTemplate.scan(org.springframework.data.redis.core.ScanOptions
.scanOptions().match(SESSION_KEY_PREFIX + "*").count(100).build())) {
while (cursor.hasNext()) {
cursor.next();
count++;
}
}
if (count > 0) {
log.debug("教务系统活跃会话数: {}（Redis TTL 自动过期）", count);
}
} catch (Exception e) {
log.debug("教务系统会话清理任务执行异常: {}", e.getMessage());
}
}

    // ==================== 辅助方法 ====================

    /** 校验登录是否成功（CAS 成功后会重定向离开登录页） */
    private void checkLoginResult(String finalUrl, String body, boolean hasCaptcha) {
        String lowerUrl = finalUrl.toLowerCase();
        // 仍停留在登录页 → 认证失败
        boolean stillOnLogin = lowerUrl.contains("login") || lowerUrl.contains("slogin");
        String lowerBody = body == null ? "" : body.toLowerCase();

        // 可配置的错误关键词判定（联调时可按真实系统提示补充）
        String matchedKeyword = null;
        if (body != null) {
            for (String kw : props.getLoginErrorKeywords().split(",")) {
                String k = kw.trim();
                if (!k.isEmpty() && body.contains(k)) {
                    matchedKeyword = k;
                    break;
                }
            }
        }
        if (matchedKeyword != null) {
            log.warn("教务系统登录失败, 命中关键词={}", matchedKeyword);
            if (matchedKeyword.contains("验证码")) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "验证码错误，请重新获取并输入");
            }
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "教务系统账号或密码错误");
        }
        if (stillOnLogin && !lowerBody.contains("index")) {
            log.warn("教务系统登录仍停留登录页, finalUrl={}", finalUrl);
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    hasCaptcha ? "登录失败，请检查账号密码或验证码" : "登录失败，请检查账号密码");
        }
    }

    /** 从登录后最终URL推导服务基地址（剥离 /xtgl/ 之后的页面路径，保留 WebVPN 代理前缀） */
    private String deriveServiceBase(String finalUrl) {
        int xtglIdx = finalUrl.indexOf("/xtgl/");
        if (xtglIdx > 0) {
            return finalUrl.substring(0, xtglIdx);
        }
        HttpUrl url = HttpUrl.parse(finalUrl);
        if (url == null) {
            return finalUrl;
        }
        String port = (url.port() != 80 && url.port() != 443) ? ":" + url.port() : "";
        return url.scheme() + "://" + url.host() + port;
    }

    /** 抓取学生课表（正方标准接口） */
    private String fetchCourseTable(OkHttpClient client, String serviceBase, String xnm, String xqm) throws Exception {
        RequestBody form = new FormBody.Builder()
                .add("xnm", xnm)
                .add("xqm", xqm)
                .build();
        Request req = new Request.Builder()
                .url(serviceBase + props.getCourseApiPath())
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) feige-campus")
                .post(form).build();
        try (Response resp = client.newCall(req).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) {
                log.warn("课表接口请求失败: code={}", resp.code());
                throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "获取课表失败，请稍后重试");
            }
            return resp.body().string();
        }
    }

    /** 解析正方课表JSON为导入格式 */
    private List<Map<String, Object>> parseCourses(String json) {
        List<Map<String, Object>> result = new ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(json);
            JsonNode kbList = root.path("kbList");
            if (!kbList.isArray()) {
                log.warn("课表响应无 kbList 字段, 响应片段={}", json.substring(0, Math.min(200, json.length())));
                return result;
            }
            for (JsonNode node : kbList) {
                Map<String, Object> course = new LinkedHashMap<>();
                course.put("courseName", text(node, "kcmc"));
                course.put("teacherName", text(node, "xm"));
                course.put("location", text(node, "cdmc"));
                course.put("courseType", text(node, "kcxzmc"));
                course.put("weekDay", parseIntSafe(text(node, "xqj")));
                int[] section = parseSection(text(node, "jcd"));
                course.put("sectionStart", section[0]);
                course.put("sectionEnd", section[1]);
                int[] weeks = parseWeeks(text(node, "zcd"));
                course.put("startWeek", weeks[0]);
                course.put("endWeek", weeks[1]);
                course.put("remark", text(node, "jxbmc"));
                if (course.get("courseName") != null) {
                    result.add(course);
                }
            }
        } catch (Exception e) {
            log.warn("课表JSON解析失败: {}", e.getMessage());
        }
        return result;
    }

    private String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v != null && !v.isNull() ? v.asText() : null;
    }

    private Integer parseIntSafe(String s) {
        if (!StringUtils.hasText(s)) return null;
        try {
            return Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 解析节次，兼容两种格式:
     * <ul>
     *   <li>文本范围: "1-2节"、"第3-4节" → [1,2]/[3,4]</li>
     *   <li>正方两位一组编码: 新版 /kbcx/xskbcx_cxXsKb.html 返回的 jcd 为两位一组节次编码，
     *       "0102"=第1-2节、"01020304"=第1-4节、"03"=第3节</li>
     * </ul>
     * R07-BUG-5修复: 旧实现把 "0102" 整体 parseInt 成第 102 节，导致导入课表节次错乱。
     */
    private int[] parseSection(String s) {
        if (!StringUtils.hasText(s)) return new int[]{1, 1};
        String digits = s.replaceAll("[^0-9\\-]", "");
        if (digits.contains("-")) {
            String[] parts = digits.split("-");
            try {
                return new int[]{Integer.parseInt(parts[0]), Integer.parseInt(parts[parts.length - 1])};
            } catch (NumberFormatException e) {
                log.warn("解析节次失败, 输入={}", s, e);
            }
        }
        // R07-BUG-5修复: 无分隔符且为偶数长度(>=4)时按两位一组解析，取首/尾组为起止节次
        String d = s.replaceAll("[^0-9]", "");
        if (d.length() >= 4 && d.length() % 2 == 0) {
            try {
                int start = Integer.parseInt(d.substring(0, 2));
                int end = Integer.parseInt(d.substring(d.length() - 2));
                return new int[]{start, end};
            } catch (NumberFormatException e) {
                log.warn("按两位一组解析节次失败, 输入={}", s, e);
            }
        }
        Integer v = parseIntSafe(d);
        int x = v != null ? v : 1;
        return new int[]{x, x};
    }

    /** 解析周次 "1-16周" → [1,16] */
    private int[] parseWeeks(String s) {
        if (!StringUtils.hasText(s)) return new int[]{1, 20};
        String digits = s.replaceAll("[^0-9\\-]", "");
        if (digits.contains("-")) {
            String[] parts = digits.split("-");
            try {
                return new int[]{Integer.parseInt(parts[0]), Integer.parseInt(parts[parts.length - 1])};
            } catch (NumberFormatException e) {
                log.warn("解析周次失败, 输入={}", s, e);
            }
        }
        Integer v = parseIntSafe(digits);
        int x = v != null ? v : 1;
        return new int[]{x, x};
    }

    private String defaultXnm() {
        LocalDate now = LocalDate.now();
        int startYear = now.getMonthValue() >= 8 ? now.getYear() : now.getYear() - 1;
        return startYear + "-" + (startYear + 1);
    }

    private String defaultXqm() {
        int month = LocalDate.now().getMonthValue();
        return (month >= 2 && month <= 7) ? "2" : "1";
    }
}
