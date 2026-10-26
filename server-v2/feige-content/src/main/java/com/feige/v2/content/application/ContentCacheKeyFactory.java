package com.feige.v2.content.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.content.domain.ContentOutlet;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 内容缓存 key 生成（纯字符串域，不依赖 Redis 客户端）。
 *
 * <p>硬性规则（主执行文档 §5.2）：key 必须同时包含
 * {@code tenantId + policyVersion + viewerVerificationClass}。
 * 缺任何一段都会出现下面两类事故：
 * <ul>
 *   <li>缺 policyVersion：学校把策略从 OFF 改成 VERIFIED_SAME_SCHOOL 后，
 *       有权读者缓存里的正文会原样命中给无权读者；</li>
 *   <li>缺 verificationClass：同一条内容的"放行投影"与"占位投影"共用 key，
 *       等价于把闸门退化成"谁先访问谁定义可见性"。</li>
 * </ul>
 *
 * <p>key 中的用户标识只允许出现在"作者主页"这类按作者分片的 key 上，且必须是
 * {@link ContentVisibilitySnapshot#exposedAuthorId()}——匿名内容用别名，真实 userId 不进 key。
 */
public final class ContentCacheKeyFactory {

    static final String PREFIX = "v2:content";

    /** 读者类别桶：与判定结果一一对应，而不是逐个用户占位（用户级 key 只用于作者主页列表）。 */
    public enum ViewerClass {
        ANONYMOUS, UNVERIFIED, PENDING, REJECTED, EXPIRED, REVOKED,
        VERIFIED_SAME_SCHOOL, VERIFIED_OTHER_SCHOOL, ADMIN_REVIEW
    }

    /**
     * 单个出口的 key。
     *
     * @param policyVersion 必须是<b>当前</b>策略版本（由 {@code AccessPolicyRepository} 解析），
     *                      不能用快照里的历史版本，否则版本变更后仍会命中旧条目
     */
    public String outlet(ContentOutlet outlet, long tenantId, long policyVersion, ViewerAccess viewer,
                         PublicId contentId) {
        Objects.requireNonNull(outlet, "outlet");
        requireContentId(contentId);
        return PREFIX + ":" + tenantId + ":" + policyVersion + ":" + classOf(viewer, tenantId)
                + ":" + outlet.name().toLowerCase() + ":" + contentId.value();
    }

    /** 详情 key（等价于 outlet(DETAIL, ...)，为可读性单独提供）。 */
    public String detail(long tenantId, long policyVersion, ViewerAccess viewer, PublicId contentId) {
        return outlet(ContentOutlet.DETAIL, tenantId, policyVersion, viewer, contentId);
    }

    /**
     * 列表/信息流 key：查询条件序列化后进入 key，分页游标也计入，
     * 否则不同 cursor 会共用同一 key 导致翻页错页。
     *
     * <p><b>当前生产读路径不使用该 key</b>（2026-10-12 核实）：{@code ContentOutletService.list()}
     * 与 {@code toItems()} 只做"判定 + 投影"，全文没有 cache.get/put——列表出口是<b>刻意不缓存</b>的。
     * 原因是下面的读者维度只到"类别"（{@code VERIFIED_SAME_SCHOOL} 等）：同一学校的两名已认证
     * 用户会落进同一个桶，而 V55 拉黑后置过滤（{@code BlockVisibilityPort}）是<b>按人</b>生效的，
     * 两个同桶用户的候选集并不相同。一旦按本方法缓存列表投影，A 的过滤结果会被发给 B——
     * 那不是缓存陈旧，而是可见性越界。若日后要开列缓存，必须先把"按人"维度（或把拉黑过滤
     * 提到缓存之外每次现算）与失效面的枚举方案一并定下来，不能只补 key。
     *
     * <p>因此 {@link #policyChangeKeys} 展开出来的 {@code ...:list:{contentId}} 系列是给
     * 详情族出口留的确定性失效面（内容维度），并<b>不代表</b>列表已有缓存需要同步失效。
     */
    public String list(long tenantId, long policyVersion, ViewerAccess viewer, ContentListQuery query,
                       PublicId exposedAuthorId) {
        Objects.requireNonNull(query, "query");
        String dimension = switch (query.scope()) {
            case FEED -> "feed";
            case FOLLOWING -> "following:" + requireContentId(query.authorId()).value();
            case AUTHOR_HOME -> "author:" + requireContentId(exposedAuthorId).value();
            case BOARD -> "board:" + query.boardId().value();
            case TOPIC -> "topic:" + query.topicId().value();
            case THREAD -> "thread:" + query.threadRootId().value();
            case REVIEW_QUEUE -> "review";
            case HOT -> "hot";
        };
        return PREFIX + ":" + tenantId + ":" + policyVersion + ":" + classOf(viewer, tenantId)
                + ":list:" + dimension + ":"
                + (query.cursor() == null ? "first" : dimensionOf(query.cursor()))
                + ":" + query.limit();
    }

    public String search(long tenantId, long policyVersion, ViewerAccess viewer, String keyword) {
        if (keyword == null) {
            throw ErrorCode.VALIDATION_FAILED.of("检索 key 缺少关键词");
        }
        return PREFIX + ":" + tenantId + ":" + policyVersion + ":" + classOf(viewer, tenantId)
                + ":search:" + dimensionOf(keyword);
    }

    /**
     * 游标/关键词的 key 维度：SHA-256 前 16 字节 hex（fullaudit-20261006 D-FA-075）。
     * 原实现用 {@code Integer.toHexString(hashCode())}——32 位哈希在"同租户同读者类别"
     * 的既定 key 前缀下碰撞即串页/串词（"Aa"/"BB" 这类同 2112 哈希对可被有意构造）；
     * 128 位截断让有意碰撞在工程上不可行，key 长度也稳定可控，异常字符不再进入 key 结构。
     */
    private static String dimensionOf(String value) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest, 0, 16);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("JVM 缺少 SHA-256", impossible);
        }
    }

    /** 分享视图不缓存：令牌本身已是一次性入口，缓存会让"撤回头像/删除内容"的失效窗口不可控。 */
    public String share(long tenantId, long policyVersion, ViewerAccess viewer, PublicId contentId) {
        return outlet(ContentOutlet.SHARE, tenantId, policyVersion, viewer, contentId);
    }

    /** 策略版本探针：只随版本变化，用于快速判断"这一代缓存整体作废了"。 */
    public String policyProbe(long tenantId, long policyVersion) {
        return PREFIX + ":probe:" + tenantId + ":" + policyVersion;
    }

    /** 写操作结果里回传给适配器的"待失效 key 模式"：读者类别用通配位，实现方按已知类别展开删除。 */
    public String detailKeyPattern(long tenantId, long policyVersion, PublicId contentId) {
        return PREFIX + ":" + tenantId + ":" + policyVersion + ":*:" + ContentOutlet.DETAIL.name().toLowerCase()
                + ":" + Objects.requireNonNull(contentId, "contentId").value();
    }

    public ViewerClass classOf(ViewerAccess viewer, long tenantId) {
        Objects.requireNonNull(viewer, "viewer");
        if (viewer.administrative()) {
            return ViewerClass.ADMIN_REVIEW;
        }
        if (viewer.anonymous()) {
            return ViewerClass.ANONYMOUS;
        }
        if (viewer.verified()) {
            Long school = viewer.verificationSchoolId();
            return school != null && school == tenantId
                    ? ViewerClass.VERIFIED_SAME_SCHOOL : ViewerClass.VERIFIED_OTHER_SCHOOL;
        }
        VerificationStatus status = viewer.verification() == null ? VerificationStatus.UNVERIFIED
                : viewer.verification();
        return switch (status) {
            case PENDING -> ViewerClass.PENDING;
            case REJECTED -> ViewerClass.REJECTED;
            case EXPIRED -> ViewerClass.EXPIRED;
            case REVOKED -> ViewerClass.REVOKED;
            default -> ViewerClass.UNVERIFIED;
        };
    }

    /**
     * 策略变更后的批量失效 key：按 (学校, 陈旧版本) × 内容出口 × 读者类别展开。
     *
     * <p>不做前缀 SCAN：Redis 前缀扫描在生产上是长事务热点，宁可枚举有限的确定性 key。
     *
     * @param contentIds 受影响内容（同一学校）
     * @param authorIds  受影响作者的<b>公开标识</b>（匿名内容传别名 ID）
     */
    public List<String> policyChangeKeys(long tenantId, long stalePolicyVersion, Collection<PublicId> contentIds,
                                         Collection<PublicId> authorIds) {
        Set<String> keys = new LinkedHashSet<>();
        for (PublicId contentId : safe(contentIds)) {
            for (ContentOutlet outlet : ContentOutlet.values()) {
                for (ViewerClass clazz : ViewerClass.values()) {
                    keys.add(PREFIX + ":" + tenantId + ":" + stalePolicyVersion + ":" + clazz
                            + ":" + outlet.name().toLowerCase() + ":" + contentId.value());
                }
            }
        }
        for (PublicId authorId : safe(authorIds)) {
            for (ViewerClass clazz : ViewerClass.values()) {
                keys.add(PREFIX + ":" + tenantId + ":" + stalePolicyVersion + ":" + clazz + ":list:author:"
                        + authorId.value() + ":first:20");
            }
        }
        return List.copyOf(keys);
    }

    /**
     * 单个读者认证状态变化后的失效 key（身份上下文事件 {@code studentVerification.changed} 消费方使用）。
     *
     * @param previousClass 变化<b>前</b>的读者类别，决定哪些 key 里可能存着他旧的高光投影
     */
    public List<String> viewerVerificationChangeKeys(long tenantId, long policyVersion, PublicId viewerId,
                                                     ViewerClass previousClass, Collection<PublicId> contentIds) {
        Objects.requireNonNull(previousClass, "previousClass");
        Set<String> keys = new LinkedHashSet<>();
        for (PublicId contentId : safe(contentIds)) {
            for (ContentOutlet outlet : ContentOutlet.values()) {
                keys.add(PREFIX + ":" + tenantId + ":" + policyVersion + ":" + previousClass
                        + ":" + outlet.name().toLowerCase() + ":" + contentId.value());
            }
        }
        if (viewerId != null) {
            // 该用户作为作者的信息流列表 key 也要失效：他的内容现在可能被更多读者看到。
            for (ViewerClass clazz : ViewerClass.values()) {
                keys.add(PREFIX + ":" + tenantId + ":" + policyVersion + ":" + clazz
                        + ":list:author:" + viewerId.value() + ":first:20");
            }
        }
        return List.copyOf(keys);
    }

    private static Collection<PublicId> safe(Collection<PublicId> ids) {
        return ids == null ? List.of() : ids;
    }

    private static PublicId requireContentId(PublicId id) {
        if (id == null) {
            throw ErrorCode.VALIDATION_FAILED.of("缓存 key 缺少内容/作者标识");
        }
        return id;
    }

    /** 便于断言与实现复用的分段构造。 */
    public List<String> allOutletKeys(long tenantId, long policyVersion, ViewerAccess viewer, PublicId contentId) {
        List<String> keys = new ArrayList<>();
        for (ContentOutlet outlet : ContentOutlet.values()) {
            keys.add(outlet(outlet, tenantId, policyVersion, viewer, contentId));
        }
        return List.copyOf(keys);
    }
}
