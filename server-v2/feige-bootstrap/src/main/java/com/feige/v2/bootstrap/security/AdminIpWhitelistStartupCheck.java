package com.feige.v2.bootstrap.security;

import java.util.List;
import java.util.Objects;

import com.feige.v2.identity.port.AdminIpWhitelistPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;

/**
 * 管理后台 IP 白名单空表 fail-closed 的启动校验（R-13 / 单元4 A1）。
 *
 * <p>旧行为：{@code admin_ip_whitelist} 空表时 {@code AdminIpWhitelistFilter} 用
 * {@code Matcher.EMPTY} 恒放行——"未配置 = 不限制"。在 prod 上这就是管理端入口对全网开放，
 * 只靠登录凭证兜底；部署清单一旦漏配白名单，没有任何机器判据会阻止发布。
 *
 * <p>新行为（{@code feige.v2.admin.require-configured=true}，prod profile 默认开）：
 * 启动期读一次白名单表，空表直接抛异常拒绝启动；读库失败同样拒绝启动（fail-closed），
 * 不能把"读不到白名单"解释成"不需要白名单"。
 *
 * <p>为什么放在启动期而不是每请求：空表是部署配置事实，不是运行期抖动；启动即失败能在
 * 发布/滚动更新阶段暴露，而不是靠某个凌晨的管理端请求。运行期增删条目仍按 5s 短缓存生效
 * （{@code CachingAdminIpWhitelistMatcher}），本校验只在装配时跑一次。
 */
public final class AdminIpWhitelistStartupCheck implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(AdminIpWhitelistStartupCheck.class);

    private final AdminIpWhitelistPort ipWhitelist;
    private final boolean requireConfigured;

    public AdminIpWhitelistStartupCheck(AdminIpWhitelistPort ipWhitelist, boolean requireConfigured) {
        this.ipWhitelist = Objects.requireNonNull(ipWhitelist, "ipWhitelist");
        this.requireConfigured = requireConfigured;
    }

    @Override
    public void afterPropertiesSet() {
        if (!requireConfigured) {
            log.info("管理后台 IP 白名单空表强校验未开启（feige.v2.admin.require-configured=false），"
                    + "空表仍按旧口径恒放行；prod 必须开启");
            return;
        }
        List<AdminIpWhitelistPort.Entry> entries;
        try {
            entries = ipWhitelist.list();
        } catch (RuntimeException readFailed) {
            throw new IllegalStateException(
                    "管理后台 IP 白名单强校验已开启（feige.v2.admin.require-configured=true），"
                            + "但读取 admin_ip_whitelist 失败，按 fail-closed 拒绝启动。"
                            + "请先确认数据库连通性与 V88 迁移已执行，再重试启动。", readFailed);
        }
        if (entries.isEmpty()) {
            throw new IllegalStateException(
                    "管理后台 IP 白名单强校验已开启（feige.v2.admin.require-configured=true 或 "
                            + "FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED=true），但 admin_ip_whitelist 表为空："
                            + "空表 = 管理端入口对全网开放，按 fail-closed 拒绝启动。"
                            + "修复方式（任选其一）："
                            + "① 先用 SQL 写入至少一条白名单。注意 id 是 BINARY(16) 的 UUIDv7"
                            + "（32 位十六进制，非空）；MySQL 8.4 的 UUID() 是 v1，会被 PublicId 校验拒绝，"
                            + "须用支持 UUIDv7 的应用/工具生成。示例："
                            + "INSERT INTO admin_ip_whitelist (id, cidr, note) VALUES "
                            + "(X'0192a1b2c3d4e5f60718293a4b5c6d7e', '<运维出口CIDR>', 'bootstrap');"
                            + "，再重启；② 确认不启用该强校验时，显式设置环境变量 "
                            + "FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED=false（不接受在生产这样做）。");
        }
        log.info("管理后台 IP 白名单强校验通过：生效条目 {} 条", entries.size());
    }
}
