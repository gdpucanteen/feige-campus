package com.feige.service.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 教务系统导入配置
 * 对接正方教务系统（经 WebVPN + CAS 单点登录）
 *
 * 默认值适配广东药科大学(GDPU)，其他学校可通过环境变量覆盖。
 */
@Component
@ConfigurationProperties(prefix = "edu-system")
@Data
public class EduSystemProperties {

    /** 是否启用教务系统导入 */
    private boolean enabled = true;

    /** 教务系统登录入口（会重定向到 CAS/WebVPN 登录页） */
    private String loginUrl = "http://jwsys.gdpu.edu.cn/xtgl/login_slogin.html";

    /** 学生课表查询接口路径（正方系统标准路径） */
    private String courseApiPath = "/kbcx/xskbcx_cxXsKb.html";

    /** CAS 登录表单中用户名字段名 */
    private String usernameField = "username";

    /** CAS 登录表单中密码字段名 */
    private String passwordField = "password";

    /** CAS 登录表单中验证码字段名（无验证码时忽略） */
    private String captchaField = "captcha";

    /**
     * 密码加密模式：
     * <ul>
     *   <li>{@code none} — 明文提交（适用于 CAS 包装登录，如 GDPU 联奕 UAP，默认）。
     *       注意: 明文模式必须依赖 HTTPS 传输加密；登录地址非 HTTPS 时服务端将直接拒绝提交（见 {@link #allowInsecure}）</li>
     *   <li>{@code rsa-zhengfang} — 正方原生 RSA 加密（先取公钥加密密码再以 mm 字段提交），
     *       推荐在对接正方原生登录页时使用</li>
     * </ul>
     * R07-BUG-10说明: 报告建议把默认值改为 rsa-zhengfang，但默认对接的 GDPU 为 CAS 包装登录(联奕 UAP)，
     * 不支持正方原生 RSA 公钥接口，改默认值会破坏该场景；故保留 none 并以"非 HTTPS 强制阻断"作为主防护。
     */
    private String passwordEncryptMode = "none";

    /**
     * R07-BUG-10修复: 是否允许向非 HTTPS 教务系统以明文模式提交账号密码。
     * 默认 {@code false} —— CAS 明文模式下检测到非 HTTPS 登录地址将抛出 SERVICE_UNAVAILABLE（fail-fast），
     * 防止用户教务系统密码在服务端→教务系统链路上明文可截获。
     * 仅在明确知悉风险（如内网测试环境）时显式配置 {@code edu-system.allow-insecure=true} 放行。
     */
    private boolean allowInsecure = false;

    /** 正方公钥获取接口路径（rsa-zhengfang 模式使用） */
    private String publicKeyPath = "/xtgl/login_getPublicKey.html";

    /** 正方原生登录用户名字段名（rsa-zhengfang 模式使用） */
    private String rsaUsernameField = "yhm";

    /** 正方原生登录加密密码字段名（rsa-zhengfang 模式使用） */
    private String rsaPasswordField = "mm";

    /** 正方原生登录 csrftoken 字段名（rsa-zhengfang 模式使用） */
    private String csrfTokenField = "csrftoken";

    /**
     * 登录失败判定关键词（逗号分隔）。
     * 响应正文命中任一关键词即视为登录失败。联调时可按真实系统提示补充。
     */
    private String loginErrorKeywords = "密码错误,账号不存在,用户名或密码,验证码错误,验证码不正确,账号被锁定,authentication";

    /** 请求超时(秒) */
    private int timeoutSeconds = 30;

    /** 会话缓存有效期(秒)，用于暂存验证码阶段的 Cookie */
    private int sessionTtlSeconds = 300;
}
