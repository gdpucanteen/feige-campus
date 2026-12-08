package com.feige.v2.web.config;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 发布期开关（{@code feige.v2.release.*}）。
 *
 * <p>版本下限必须是"配置驱动、启动生效"，不能做成运行期可改的后台按钮：
 * 客户端协议版本跟着镜像走，放开下限却不换实现，等于把旧字段名的请求放进新协议。
 *
 * <p>停写则不同：切换窗口的动作是 {@code kubectl patch configmap}，它不会重启 Pod，
 * 所以停写判据必须能在运行期改变 —— 见 {@code WriteGate}。这里的 {@code writeFrozen}
 * 因此只是"启动即停写"的下限（compose 形态与灾备演练用），闸门文件是叠加在它之上的开关。
 *
 * @param minimumClientVersion 允许的最低客户端语义版本；缺省 2.0.0（V2 首个版本）
 * @param writeFrozen          启动即停写；只放行读请求与支付回调
 * @param publicPaths          无需登录态即可访问的路径；以 {@code /} 结尾表示该目录下全部公开，
 *                             否则是精确路径（见 {@code V2AuthenticationFilter#isPublicPath}）
 * @param gateExemptPaths      连版本闸门与停写一起豁免的路径（回调、健康检查）
 * @param writeGateFile        停写闸门文件（k8s 形态由 ConfigMap 热挂载）；空表示不看文件
 */
@ConfigurationProperties(prefix = "feige.v2.release")
// 刻意只留一个构造器：@ConfigurationProperties 的 record 出现两个候选构造器时，Boot 无法判定该绑哪个，
// 会在启动期拒绝绑定整个 feige.v2.release 前缀。想加"便捷构造器"请先解 V2ReleasePropertiesBindingTest 的红灯。
public record V2GatewayProperties(String minimumClientVersion,
                                  boolean writeFrozen,
                                  List<String> publicPaths,
                                  List<String> gateExemptPaths,
                                  String writeGateFile) {

    /**
     * 缺省公开集与契约里那份"封闭例外清单"一一对应（{@code contract.spec.ts} 的
     * {@code PUBLIC_OPERATIONS}：register / login / refresh / 两个支付回调 /
     * listPublicCampuses / 两个健康探针）。
     * 刻意不写 {@code /api/v2/auth/}：那会把 me、改密、会话管理一起变成免验签。
     *
     * <p>{@code /actuator/} 必须在公开集里：K8s 的 liveness/readiness 探针与 ServiceMonitor
     * 抓 {@code /actuator/prometheus} 都不会带 {@code Authorization} 或 {@code X-Client-Version}，
     * 一旦被闸门/认证拦下，探针全部失败 → 副本被反复重启，切换窗口看起来像"V2 起不来"。
     * 暴露面只有 health/info/metrics/prometheus（{@code show-details: never}，prod 不带组件明细），
     * 业务接口一个不在其中。
     *
     * <p>{@code /api/v2/ws/chat} 同理：浏览器 WebSocket API 不能自定义请求头，两个过滤器
     * 在升级请求上永远拿不到凭据——鉴权由 {@code ChatHandshakeInterceptor} 以
     * {@code Sec-WebSocket-Protocol} 子协议完成（缺/坏令牌 401、非学生 403），语义不变：
     * 公开 ≠ 忽略令牌。SSE 两条流式路由不在公开集——它们由流式 fetch 发起，能带
     * {@code Authorization} 头，走常规认证。
     *
     * <p>{@code /api/v2/campuses}（V78 公开校区列表）：注册页在拿到令牌之前就要选校区、
     * 小程序登录前要做"定位到校"就近匹配。返回只有校区 ID/名称/坐标，没有任何账号或
     * 业务数据——匿名可接受，带了坏令牌仍被认证过滤器拒（公开 ≠ 忽略令牌）。
     */
    private static final List<String> DEFAULT_PUBLIC_PATHS = List.of(
            "/api/v2/auth/register", "/api/v2/auth/login", "/api/v2/auth/refresh",
            "/api/v2/auth/wechat/session",
            // V71 匿名自助找回通道：图形验证码签发与密码重置挑战/确认。确认端点的安全
            // 依赖"挑战 + 全部密保答案 + 一次性预算"，不是登录态——公开 ≠ 忽略判定。
            "/api/v2/auth/captcha", "/api/v2/auth/password-reset/challenge",
            "/api/v2/auth/password-reset/confirm",
            // V78 公开校区列表：注册页选校区 + 就近校区检测（见类注）。
            "/api/v2/campuses",
            // V109 协议/政策公开读：注册页/登录弹窗在拿到令牌前就要展示用户协议与隐私政策。
            // 服务端只回 PUBLISHED 行，DRAFT/OFFLINE 一律 404（不向匿名调用者泄漏草稿存在）。
            "/api/v2/agreements",
            "/api/v2/agreements/",
            // M2 账号封禁申诉：封禁账号无法登录，申诉必须在拿到令牌之前提交。边界不是登录态，
            // 而是 IP 限流（auth-recovery 5/min）+ 学校公开目录校验 + 内容加密 + 不查账号存在性。
            "/api/v2/account-appeals",
            // V137 平台客服联系方式：帮助页「微信客服」入口的引导性读口。响应只有二维码媒体
            // UUID 与公告两项（未配置时为 null，端上隐藏入口）——没有任何账号或业务数据。
            // 二维码本体经 POST /api/v2/media/download-urls 按需换签，本路径不泄露媒体字节。
            "/api/v2/contact-support",
            "/api/v2/callbacks/", "/api/v2/health/", "/actuator/",
            "/api/v2/ws/chat");

    public V2GatewayProperties {
        minimumClientVersion = minimumClientVersion == null || minimumClientVersion.isBlank()
                ? "2.0.0" : minimumClientVersion.trim();
        publicPaths = publicPaths == null || publicPaths.isEmpty() ? DEFAULT_PUBLIC_PATHS : List.copyOf(publicPaths);
        gateExemptPaths = gateExemptPaths == null || gateExemptPaths.isEmpty()
                ? List.of("/api/v2/callbacks/", "/api/v2/health/", "/actuator/", "/api/v2/ws/chat")
                : List.copyOf(gateExemptPaths);
    }
}
