package com.feige.v2.platform.operation;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.time.TimeProvider;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * 原生页皮肤配置（V160）：平台级单行 {@code page_skin_config} 的解析、校验与带理由的 CAS 保存。
 *
 * <p>背景：feed/publish/chat 等原生 Vue 页面不经过低代码渲染器，节点级样式无法在装修编辑器里
 * 调整；本服务给它们一条"页面级令牌"通道——管理端按 pageKey 覆盖 design-tokens 的 CSS 变量
 * （底色/卡面/文字/描边/按钮/输入框/圆角/线粗），端上按当前路由套用。保存即生效（读取 60s
 * TTL 缓存 + 保存后本实例即时失效），不引入发布单。
 *
 * <p>校验语义（逐 token 拒绝，绝不静默过滤）：
 * <ul>
 *   <li>pageKey 小写 kebab-case，1~64 位；最多 100 个页面；</li>
 *   <li>颜色令牌只接受 {@code #RRGGBB}；</li>
 *   <li>长度令牌只接受 0~200 的整数（rpx；描边类 0~20）；</li>
 *   <li>不在白名单内的 token 直接 400，避免把任意 CSS 注入端上。</li>
 * </ul>
 */
public final class PageSkinService {

    private static final long CACHE_TTL_MILLIS = 10_000L;
    public static final int MAX_PAGES = 100;
    public static final int MAX_TOKEN_VALUE_LENGTH = 64;

    private static final Pattern PAGE_KEY_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]{0,63}$");
    private static final Pattern HEX_PATTERN = Pattern.compile("^#[0-9a-fA-F]{6}$");

    /** 颜色令牌白名单（与契约 PageSkinTokens 的 color 类字段逐项对齐）。 */
    public static final Map<String, String> COLOR_TOKENS = Map.ofEntries(
            Map.entry("bg", "页面底色"),
            Map.entry("surface", "卡面底色"),
            Map.entry("surfaceMuted", "次级面"),
            Map.entry("text", "正文色"),
            Map.entry("textSecondary", "次要文字"),
            Map.entry("textTertiary", "元信息"),
            Map.entry("border", "常规描边"),
            Map.entry("borderStrong", "强描边"),
            Map.entry("hairline", "发丝线"),
            Map.entry("fieldBg", "输入框底色"),
            Map.entry("fieldBorder", "输入框描边"),
            Map.entry("primary", "品牌主色"),
            Map.entry("cta", "主行动色"),
            Map.entry("onCta", "CTA 压字色"),
            Map.entry("danger", "危险色"),
            Map.entry("success", "成功色"),
            Map.entry("warning", "警告色"),
            Map.entry("btnBg", "按钮底色"),
            Map.entry("btnText", "按钮文字"),
            Map.entry("btnBorderColor", "按钮描边色"),
            Map.entry("btnSoftBg", "软底按钮底色"),
            Map.entry("btnSoftText", "软底按钮文字"),
            Map.entry("btnPlainBg", "朴素按钮底色"),
            Map.entry("btnPlainText", "朴素按钮文字"),
            Map.entry("btnGhostText", "描边按钮文字"),
            Map.entry("btnGhostBorderColor", "描边按钮边框色"),
            Map.entry("btnDangerBg", "危险按钮底色"),
            Map.entry("btnDangerText", "危险按钮文字"),
            Map.entry("btnGhostDangerBg", "危险描边按钮底色"),
            Map.entry("btnGhostDangerText", "危险描边按钮文字"),
            Map.entry("btnGhostDangerBorderColor", "危险描边按钮边框色"),
            Map.entry("cardBg", "卡片底色"),
            Map.entry("cardBorderColor", "卡片描边色"),
            Map.entry("dividerColor", "分隔线颜色"),
            Map.entry("inputBg", "输入框底色"),
            Map.entry("inputBorderColor", "输入框描边"));

    /** 长度令牌白名单（rpx 整数）。 */
    public static final Map<String, String> LENGTH_TOKENS = Map.ofEntries(
            Map.entry("radiusSm", "小圆角"),
            Map.entry("radiusMd", "中圆角"),
            Map.entry("radiusLg", "大圆角"),
            Map.entry("btnRadius", "按钮圆角"),
            Map.entry("cardRadius", "卡片圆角"),
            Map.entry("inputRadius", "输入框圆角"),
            Map.entry("btnBorderWidth", "按钮描边粗细"),
            Map.entry("btnGhostBorderWidth", "描边按钮边框粗细"),
            Map.entry("btnDangerBorderWidth", "危险按钮边框粗细"),
            Map.entry("btnGhostDangerBorderWidth", "危险描边按钮边框粗细"),
            Map.entry("cardBorderWidth", "卡片描边粗细"),
            Map.entry("inputBorderWidth", "输入框描边粗细"),
            Map.entry("dividerWidth", "分隔线粗细"));

    private final PageSkinStore store;
    private final TimeProvider time;
    private final AtomicReference<Cached> cache = new AtomicReference<>();

    private record Cached(Resolved resolved, Instant fetchedAt) {
    }

    public PageSkinService(PageSkinStore store, TimeProvider time) {
        this.store = Objects.requireNonNull(store, "store");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 当前生效皮肤（缓存 60s；读取失败回落空配置，页面按 design-tokens 缺省渲染）。 */
    public Resolved current() {
        Instant now = time.now();
        Cached cached = cache.get();
        if (cached != null && cached.fetchedAt().plusMillis(CACHE_TTL_MILLIS).isAfter(now)) {
            return cached.resolved();
        }
        Map<String, Map<String, String>> skins = Map.of();
        long version = 0L;
        Instant updatedAt = now;
        try {
            Optional<PageSkinStore.StoredSkins> stored = store.load();
            if (stored.isPresent()) {
                skins = stored.get().skins();
                version = stored.get().version();
                updatedAt = stored.get().updatedAt();
            }
        } catch (RuntimeException failure) {
            // 与 nav_config 同口径：皮肤读不出来不能拖垮页面，回落缺省。
        }
        Resolved resolved = new Resolved(skins, version, updatedAt);
        cache.set(new Cached(resolved, now));
        return resolved;
    }

    /**
     * @return 新版本号；{@code CONFLICT}=乐观锁冲突，{@code VALIDATION_FAILED}=校验不过
     */
    public long update(Map<String, Map<String, String>> skins, long expectedVersion,
                       String reason, String updatedBy) {
        if (reason == null || reason.isBlank() || reason.strip().length() < 2 || reason.strip().length() > 200) {
            throw ErrorCode.VALIDATION_FAILED.of("页面皮肤变更必须携带理由（2~200 字，进变更记录）");
        }
        Map<String, Map<String, String>> normalized = validateAndNormalize(skins);
        long newVersion = store.casUpdate(normalized, expectedVersion, reason.strip(), updatedBy, time.now());
        Instant now = time.now();
        cache.set(new Cached(new Resolved(normalized, newVersion, now), now));
        return newVersion;
    }

    // ---------------- 校验与归一 ----------------

    static Map<String, Map<String, String>> validateAndNormalize(Map<String, Map<String, String>> skins) {
        if (skins == null) {
            throw ErrorCode.VALIDATION_FAILED.of("页面皮肤体不能为空（清空请传空对象）");
        }
        if (skins.size() > MAX_PAGES) {
            throw ErrorCode.VALIDATION_FAILED.of("页面皮肤最多 " + MAX_PAGES + " 个页面，当前 " + skins.size());
        }
        Map<String, Map<String, String>> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, String>> page : skins.entrySet()) {
            String pageKey = page.getKey();
            if (pageKey == null || !PAGE_KEY_PATTERN.matcher(pageKey).matches()) {
                throw ErrorCode.VALIDATION_FAILED.of("页面皮肤 pageKey 非法（小写 kebab-case，1~64 位）：" + pageKey);
            }
            Map<String, String> rawTokens = page.getValue();
            if (rawTokens == null) {
                throw ErrorCode.VALIDATION_FAILED.of("页面皮肤 tokens 不能为 null：" + pageKey);
            }
            Map<String, String> tokens = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : rawTokens.entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue();
                if (value == null || value.isBlank()) {
                    continue; // 显式空值 = 撤销该 token，回落 design-tokens 缺省
                }
                String v = value.strip();
                if (COLOR_TOKENS.containsKey(key)) {
                    if (!HEX_PATTERN.matcher(v).matches()) {
                        throw ErrorCode.VALIDATION_FAILED.of(
                                "页面 " + pageKey + " 的 " + key + " 必须是 #RRGGBB，当前：" + v);
                    }
                    tokens.put(key, v);
                } else if (LENGTH_TOKENS.containsKey(key)) {
                    int n;
                    try {
                        n = Integer.parseInt(v);
                    } catch (NumberFormatException ex) {
                        throw ErrorCode.VALIDATION_FAILED.of(
                                "页面 " + pageKey + " 的 " + key + " 必须是整数 rpx，当前：" + v);
                    }
                    int max = key.endsWith("BorderWidth") || "dividerWidth".equals(key) ? 20 : 200;
                    if (n < 0 || n > max) {
                        throw ErrorCode.VALIDATION_FAILED.of(
                                "页面 " + pageKey + " 的 " + key + " 必须在 0~" + max + " 之间，当前：" + n);
                    }
                    tokens.put(key, String.valueOf(n));
                } else {
                    throw ErrorCode.VALIDATION_FAILED.of("页面 " + pageKey + " 含未登记令牌：" + key);
                }
            }
            if (!tokens.isEmpty()) {
                normalized.put(pageKey, Map.copyOf(tokens));
            }
        }
        return Map.copyOf(normalized);
    }

    /** 当前生效皮肤 + 版本/更新时间。 */
    public record Resolved(Map<String, Map<String, String>> skins, long version, Instant updatedAt) {
        public Resolved {
            skins = Map.copyOf(skins);
        }
    }
}
