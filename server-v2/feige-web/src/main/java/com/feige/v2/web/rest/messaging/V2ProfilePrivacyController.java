package com.feige.v2.web.rest.messaging;

import java.time.Instant;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.social.domain.ProfilePrivacySettings.DirectMessagePolicy;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 个人隐私设置（契约 {@code GET/PUT /api/v2/profile-privacy}）——<b>当前环境无法服务，显式 503</b>。
 *
 * <h2>缺的不是路由，是能力</h2>
 * 设置事实的读写端口 {@code com.feige.v2.social.port.ProfilePrivacySettingsPort}
 * （{@code find(accountId)} / {@code save(accountId, settings)}）与领域值对象
 * {@code ProfilePrivacySettings} 都已就位，但：
 * <ol>
 *   <li><b>没有任何实现</b>：{@code feige-infrastructure} 只有
 *       {@code JooqUserProfilePrivacyAdapter}，它实现的是另一个端口
 *       {@code UserProfilePrivacyPort}（判"别人能不能看我主页"的合成结论），
 *       不持有设置行，也没有 find/save 语义；</li>
 *   <li><b>没有装配</b>：{@code SocialConfiguration.PortBundle}/{@code SocialServices} 里既没有该端口
 *       也没有对应的应用服务，{@code V2SocialConfiguration} 因此不会产出这个 Bean——
 *       直接把它声明成构造器参数会让容器启动即
 *       {@code NoSuchBeanDefinitionException}，把整台应用一起拖下水；</li>
 *   <li><b>没有用例层</b>：契约的 PUT 是"部分更新"（{@code minProperties: 1}），需要
 *       "读现值 → 合并未提交字段 → 全量 upsert"的编排；端口自己的注释就写着
 *       "{@code save} 是全量 upsert，应用层先合成完整设置再保存"。默认值合并规则属于业务规则，
 *       不能挪到 Controller 里补——挪过来就成了第二个真源。</li>
 * </ol>
 *
 * <p>因此这里返回 {@code CAPABILITY_NOT_CONFIGURED}（503，{@code retryable=false}）：重试不会让
 * 缺失的适配器凭空出现，必须有人补一个 jOOQ 适配器（实现 {@code ProfilePrivacySettingsPort} 的
 * find/save）、一个 {@code ProfilePrivacyApplicationService}（读默认值 + 合并 + upsert）并在组装根里接线。
 * 假装"设置已保存"更糟：用户在隐私页关掉"公开我的收藏"，服务端记的却还是默认值，
 * 而主页仍按默认可见对外展示——这类错只会在纠纷里被发现。
 *
 * <p>本类<b>不声明任何依赖</b>（见上），方法签名保留契约的请求/响应形状，接线后只替换方法体。
 * 认证仍然先于拒绝发生：匿名请求由 {@code V2AuthenticationFilter} 直接 401，进到方法里的
 * 也已由 {@link V2Requests#tenant} 复核，不会把"能力未配置"当成匿名探测的免费答案。
 */
@RestController
@RequestMapping("/api/v2/profile-privacy")
public class V2ProfilePrivacyController {

    @GetMapping
    public ProfilePrivacy current(HttpServletRequest request) {
        refuseUnauthenticated(request);
        throw notConfigured("读取");
    }

    @PutMapping
    public ProfilePrivacy update(@RequestBody @Valid ProfilePrivacyUpdateRequest body, HttpServletRequest request) {
        refuseUnauthenticated(request);
        // 契约 minProperties: 1：空对象是客户端缺陷，不能和"服务端能力缺失"混成同一个 503。
        if (!body.carriesAnySetting()) {
            throw ErrorCode.VALIDATION_FAILED.of("profile-privacy 更新至少要提交一项设置");
        }
        throw notConfigured("更新");
    }

    /** 契约 {@code ProfilePrivacy}：与 {@code ProfilePrivacySettings} 字段同名，接线后可直接映射。 */
    public record ProfilePrivacy(DirectMessagePolicy directMessagePolicy, boolean showFollowingList,
                                 boolean showFavoritesList, boolean showWalletEntry, boolean allowSearchIndexing,
                                 boolean showCampusBadge, Instant updatedAt) {
    }

    /** 契约 {@code ProfilePrivacyUpdateRequest}：全部可选，缺席即"不改这项"（合并规则属于应用层）。 */
    public record ProfilePrivacyUpdateRequest(DirectMessagePolicy directMessagePolicy, Boolean showFollowingList,
                                              Boolean showFavoritesList, Boolean showWalletEntry,
                                              Boolean allowSearchIndexing, Boolean showCampusBadge) {

        boolean carriesAnySetting() {
            return directMessagePolicy != null || showFollowingList != null || showFavoritesList != null
                    || showWalletEntry != null || allowSearchIndexing != null || showCampusBadge != null;
        }
    }

    /**
     * 认证前置：过滤器已经挡掉匿名请求，这里再要一次已验签租户，是为了让"本路由需要登录"这个
     * 前提写在处理器自己身上——将来有人往 {@code publicPaths} 里加前缀，也不会把它变成匿名探测面。
     */
    private static void refuseUnauthenticated(HttpServletRequest request) {
        V2Requests.tenant(request);
    }

    private static V2Exception notConfigured(String action) {
        return ErrorCode.CAPABILITY_NOT_CONFIGURED.of("个人主页隐私设置的" + action + "用例尚未装配："
                + "ProfilePrivacySettingsPort 没有适配器也没有组装，设置行无处读写");
    }
}
