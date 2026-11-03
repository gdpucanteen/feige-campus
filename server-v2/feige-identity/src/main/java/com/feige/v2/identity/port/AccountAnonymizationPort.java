package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.List;

import com.feige.v2.kernel.id.PublicId;

/**
 * 注销账号保留期到期后的匿名化端口（CP-03 的执行者）。
 *
 * <p>注销（软删）只立墓碑并给用户报出"数据保留至 X"：保留期内账本、订单、审核记录必须能
 * 继续追溯到该账号；到期之后，身份层能安全抹掉的个人标识必须真的被抹掉，否则注销承诺
 * 只到回收期为止（PIPL 47 条）。匿名化优先于物理删除——账号行本身是账本/审计的挂靠点，
 * <b>永不删除</b>；被删的是它与自然人的可关联面。
 *
 * <p>单账号匿名化在<b>同一事务</b>内覆盖（适配器负责原子性）：
 * <ul>
 *   <li>{@code account}：{@code display_name} →「已注销用户」、{@code phone_ciphertext} 清空、
 *       {@code phone_hmac_index} 置确定性 tombstone（按账号派生，不编码手机号）、
 *       {@code status_reason} 覆写为固定标记（同时抹掉用户自填的注销理由自由文本）。
 *       {@code status} 保持 DELETED、{@code retention_until} 与 {@code deleted_at} 不动——
 *       "注销过、保留至何时"本身是必须可追溯的事实；</li>
 *   <li>{@code credential}：登录标识密文换成按行 AAD 的可解密占位密文、{@code identifier_hmac}
 *       置确定性 tombstone、口令摘要换成不可校验的占位字节。行本身<b>不得删除</b>：
 *       {@code Account.credentialId} 靠 JOIN 凭据行取回（V9），删行会让该账号的任何读路径
 *       永久 INTERNAL_ERROR。tombstone 让 {@code uk_credential_identifier} 释放，
 *       同一手机号日后可重新注册；</li>
 *   <li>{@code wechat_binding}：删行（该表自身的语义就是"解除=删行"，V56），
 *       释放 {@code uk_wechat_openid}，同一微信号日后可重新绑定新号；</li>
 *   <li>{@code mfa_enrollment_ticket}：删行——TOTP 共享密文是活能力，不是历史事实。</li>
 * </ul>
 *
 * <p><b>明确不动</b>：账本分录（append-only 合规保留）、operation_audit/审计事实（审计保留，
 * 本端口只新增"已匿名化"事实行，不改不删既有行）、login_audit（有自己的保留期 worker）、
 * 已撤销的 device_session / principal_login_state / token_revocation（死凭据与运行时事实，
 * 内容侧跨域表不在本端口范围）。
 *
 * <p>幂等语义：扫描只取"到期且尚未匿名化"的账号（以 {@code status_reason} 标记判定），
 * 并排除已记入跳过表的行；{@link #anonymize} 以条件更新推进（0 行 = 已被处理或并发副本抢先），
 * 重复执行同一账号零变化。确定性失败经 {@link #markSkipped} 记入 durable_job 跳过行
 * （BLOCKED，不自动重试，等人工修数后清理重放）——与二手评价重加密跳过表同一纪律。
 */
public interface AccountAnonymizationPort {

    /** 一条到期待匿名化的账号：账号 ID + 归属学校（审计归属用，未绑定学校为 0）。 */
    record DueAccount(PublicId accountId, long tenantId) {
    }

    /**
     * 扫一页"保留期已到、尚未匿名化"的注销账号（含未记入跳过表的），按到期时刻先后返回。
     * 批内次序确定，避免多副本重复处理同一页。
     */
    List<DueAccount> findDueBatch(Instant now, int limit);

    /**
     * 匿名化一个账号（同一事务）。
     *
     * @return true 表示本次调用完成了匿名化；false 表示该账号已匿名化或被并发副本抢先
     *         （0 行推进，调用方不得记为失败）
     */
    boolean anonymize(PublicId accountId, Instant now);

    /**
     * 把一个确定性失败记入跳过表（durable_job BLOCKED 行）。已登记过（并发或上一轮）时返回
     * false，不算失败。
     */
    boolean markSkipped(PublicId accountId, String reason, Instant now);

    /**
     * 到期尚未匿名化的账号总数（整表口径，<b>含已记入跳过表的行</b>——跳过不是清完）。
     * 供观测 Gauge 暴露，"保留期承诺已兑现"由此可证伪。
     */
    long dueBacklog(Instant now);
}
