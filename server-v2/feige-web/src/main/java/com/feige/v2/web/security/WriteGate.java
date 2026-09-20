package com.feige.v2.web.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 停写状态：启动配置与发布期闸门文件两者的并集，任一侧要求停写即停写。
 *
 * <p>为什么闸门必须是文件而不只是启动期环境变量：k8s 形态的停写动作是
 * {@code kubectl patch configmap feige-v2-write-gate}，kubelet 把新内容热同步进挂载文件、
 * 不重启 Pod。若应用只在启动时读一次配置，patch 下去没有任何效果，而操作员看到的是
 * "命令退出码 0"。切换窗口里这比压根不停写更危险：ETL 会与在线写入同时提交，事后无法对账。
 *
 * <p>文件语义与 docker 形态的 nginx 边缘闸门保持同一条规则（{@code nginx.conf} 里
 * {@code if (!-f .../write-enabled) → 503}，即"缺文件就是关"）：
 * 内容 {@code true} 允许写入；其余一切（{@code false}、空、非预期值、读不到、文件不存在）停写。
 * 让异常落到"停写"而不是"放行"，是因为两种失败的可恢复性不对称 ——
 * 误停写是可用性事故，改掉文件即恢复；误放行是数据事故，只能靠账本反查。
 */
public final class WriteGate {

    /** 闸门文件里"允许写入"的唯一取值；大小写不敏感，其余一律视为停写。 */
    public static final String WRITES_ALLOWED = "true";

    private static final String SOURCE_STARTUP = "startup-config";

    private final boolean frozenAtStartup;
    private final Path gateFile;

    private WriteGate(boolean frozenAtStartup, Path gateFile) {
        this.frozenAtStartup = frozenAtStartup;
        this.gateFile = gateFile;
    }

    /** 只有启动配置参与判定（compose / 单机形态，没有闸门文件可挂）。 */
    public static WriteGate fromStartupConfig(boolean frozenAtStartup) {
        return new WriteGate(frozenAtStartup, null);
    }

    /**
     * 叠加一个闸门文件。{@code gateFile} 为空时退化为 {@link #fromStartupConfig(boolean)}，
     * 这样"没配文件"和"配了但文件缺失"是两件不同的事：前者按设计不看文件，
     * 后者按上面的不对称原则停写。
     */
    public static WriteGate fileBacked(boolean frozenAtStartup, String gateFile) {
        if (gateFile == null || gateFile.isBlank()) {
            return fromStartupConfig(frozenAtStartup);
        }
        return new WriteGate(frozenAtStartup, Path.of(gateFile.trim()));
    }

    public boolean frozen() {
        return frozenAtStartup || fileRequestsFreeze();
    }

    /** 当前停写判据来自哪里，供 {@code /api/v2/health/ready} 如实下发（不含文件内容）。 */
    public String source() {
        if (!frozenAtStartup && gateFile == null) {
            return SOURCE_STARTUP;
        }
        if (gateFile == null) {
            return SOURCE_STARTUP;
        }
        return frozenAtStartup ? SOURCE_STARTUP + "+" + gateFile : gateFile.toString();
    }

    private boolean fileRequestsFreeze() {
        if (gateFile == null) {
            return false;
        }
        String value;
        try {
            value = Files.readString(gateFile, StandardCharsets.UTF_8).trim();
        } catch (IOException | RuntimeException unreadable) {
            // 包含 NoSuchFileException：显式配了闸门文件却读不到，说明清单被改坏了 —— 关写入口。
            return true;
        }
        return !WRITES_ALLOWED.equalsIgnoreCase(value);
    }
}
