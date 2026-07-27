package com.feige.service.domain.course.service.impl;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.config.EduSystemProperties;
import com.feige.service.config.MemoryCookieJar;
import com.feige.service.domain.course.service.CourseImportService;
import com.feige.service.domain.course.service.EduSystemService;
import com.feige.service.domain.course.util.ZhengfangRsaEncryptor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 教务系统导入服务实现
 *
 * 对接正方教务系统（经 WebVPN + CAS 单点登录）。整体流程:
 * 1. getCaptcha(): 访问登录入口 → 跟随 CAS/WebVPN 重定向到登录页 → 解析表单(execution/验证码) → 缓存会话Cookie
 * 2. loginAndImport(): 复用会话Cookie提交登录 → 跟随重定向完成认证 → 抓取课表API → 解析 → 复用 CourseImportService 入库
 *
 * 安全说明: 用户密码仅用于本次登录转发，不落库、不打日志。
 *
 * 注意: 各校 CAS/WebVPN 表单字段与验证码机制存在差异，本实现基于通用 CAS 流程，
 *       关键字段已通过 EduSystemProperties 配置化，并附带详细日志便于按真实环境微调。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EduSystemServiceImpl implements EduSystemService {

    private final EduSystemProperties props;
    private final CourseImportService courseImportService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 会话上下文缓存: sessionId → 登录上下文（含CookieJar） */
    private final Map<String, LoginContext> sessionStore = new ConcurrentHashMap<>();

    private OkHttpClient baseClient;

    private synchronized OkHttpClient client() {
        if (baseClient == null) {
            baseClient = new OkHttpClient.Builder()
                    .connectTimeout(Duration.ofSeconds(props.getTimeoutSeconds()))
                    .readTimeout(Duration.ofSeconds(props.getTimeoutSeconds()))
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build();
        }
        return baseClient;
    }

    /** 登录上下文 — 缓存验证码阶段的Cookie与表单信息 */
    private static class LoginContext {
        MemoryCookieJar cookieJar;
        String formAction;     // 登录表单提交地址(绝对URL)
        String execution;      // CAS execution token（可能为null）
        String csrftoken;      // 正方原生登录 csrftoken（可能为null）
        String finalLoginUrl;  // 跟随重定向后落地的登录页 URL
        String serviceBase;    // 推导出的服务基地址（用于拼公钥/课表接口）
        List<String> inputFields = new ArrayList<>(); // 登录页表单字段名（诊断用）
        boolean rsaHint;       // 登录页是否出现 RSA 公钥线索（诊断用）
        boolean hasCaptcha;
        long createTime;
    }

    @Override
    public CaptchaResult getCaptcha() {
        if (!props.isEnabled()) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "教务系统导入功能未启用");
        }
        cleanExpiredSessions();
        String sessionId = UUID.randomUUID().toString().replace("-", "");
        LoginContext ctx = new LoginContext();
        ctx.cookieJar = new MemoryCookieJar();
        ctx.createTime = System.currentTimeMillis();

        OkHttpClient client = client().newBuilder().cookieJar(ctx.cookieJar).build();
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
                    sessionStore.put(sessionId, ctx);
                    return buildCaptchaResult(ctx, sessionId, true, captchaBase64);
                }
            }
            // 无验证码
            sessionStore.put(sessionId, ctx);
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
     */
    private FormBody buildLoginForm(LoginRequest req, LoginContext ctx, OkHttpClient client) throws Exception {
        FormBody.Builder form = new FormBody.Builder();
        if (isRsaMode()) {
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
        String url = serviceBase + props.getPublicKeyPath()
                + "?time=" + System.currentTimeMillis() + "&_=" + System.currentTimeMillis();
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
        LoginContext ctx = StringUtils.hasText(req.getSessionId())
                ? sessionStore.remove(req.getSessionId()) : null;
        if (ctx == null) {
            // 会话过期时重建一个（无验证码场景可直接登录）
            ctx = new LoginContext();
            ctx.cookieJar = new MemoryCookieJar();
            ctx.formAction = props.getLoginUrl();
            // 修复: 重建会话时同步推导服务基地址，避免 RSA 模式下公钥接口 URL 拼接为 null
            ctx.serviceBase = deriveServiceBase(props.getLoginUrl());
        }

        OkHttpClient client = client().newBuilder().cookieJar(ctx.cookieJar).build();
        try {
            // 1. 构建登录表单（按加密模式分支：CAS 明文 / 正方 RSA）
            FormBody form = buildLoginForm(req, ctx, client);
            log.info("教务系统登录提交: mode={}, formAction={}, username={}",
                    props.getPasswordEncryptMode(), ctx.formAction, req.getUsername());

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

    /** 解析节次 "1-2节" → [1,2] */
    private int[] parseSection(String s) {
        if (!StringUtils.hasText(s)) return new int[]{1, 1};
        String digits = s.replaceAll("[^0-9\\-]", "");
        if (digits.contains("-")) {
            String[] parts = digits.split("-");
            try {
                return new int[]{Integer.parseInt(parts[0]), Integer.parseInt(parts[parts.length - 1])};
            } catch (Exception ignored) {}
        }
        Integer v = parseIntSafe(digits);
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
            } catch (Exception ignored) {}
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

    private void cleanExpiredSessions() {
        long ttl = props.getSessionTtlSeconds() * 1000L;
        long now = System.currentTimeMillis();
        sessionStore.entrySet().removeIf(e -> now - e.getValue().createTime > ttl);
    }
}
