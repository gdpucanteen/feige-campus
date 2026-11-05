package com.feige.v2.identity.application;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.platform.PublishedAgreementSnapshot;
import com.feige.v2.identity.domain.ConsentRecord;
import com.feige.v2.identity.port.PublishedAgreementQueryPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 同意事实的校验规则（V-20 同意闭环）：docKey 词表 + 「提交版本 = 当前 PUBLISHED 版本」。
 *
 * <p>注册（{@code RegistrationService#registerInTx}，同事务内）与再同意
 * （{@link ConsentApplicationService}）共用本规则，保证两条链路的口径逐字一致。
 * 校验失败一律 {@link ErrorCode#VALIDATION_FAILED}（400），错误消息<b>明细到条目</b>
 * （consents[下标] docKey + 实际提交版本 + 服务端当前版本），客户端能逐条渲染。
 *
 * <p>「docKey 必须 USER_AGREEMENT + PRIVACY_POLICY 至少两条」是注册门槛；RIDER_AGREEMENT
 * 在骑手链路需要时随版本升级经 {@code POST /consents} 再同意。可同意键集不含
 * MEMBERSHIP_AGREEMENT（会员协议二期接入时再扩，与 C 端公开读词表保持可追溯的差集）。
 */
final class ConsentRules {

    /** 注册流程必须同意的两条（缺一即 400）。 */
    static final String KEY_USER_AGREEMENT = "USER_AGREEMENT";
    static final String KEY_PRIVACY_POLICY = "PRIVACY_POLICY";
    /** 登录后可再同意的骑手协议（版本升级推送场景）。 */
    static final String KEY_RIDER_AGREEMENT = "RIDER_AGREEMENT";

    static final Set<String> REGISTRATION_REQUIRED = Set.of(KEY_USER_AGREEMENT, KEY_PRIVACY_POLICY);
    static final Set<String> CONSENTABLE_KEYS = Set.of(KEY_USER_AGREEMENT, KEY_PRIVACY_POLICY, KEY_RIDER_AGREEMENT);

    private ConsentRules() {
    }

    /**
     * 注册链路：逐条校验并构建待落库的同意事实（不写库——由调用方在同事务内 insert）。
     *
     * @param inputs     注册请求携带的同意清单（契约 maxItems 5；服务端要求覆盖两条必同意协议）
     * @param tenantId   注册校区（同意发生地）
     * @param accountId  新账号
     * @param agreements 协议当前 PUBLISHED 版本查询端口
     * @param now        同意时刻（门面取自 TimeProvider 的注册时刻）
     */
    static List<ConsentRecord> validateRegistration(List<ConsentInput> inputs, long tenantId,
                                                    PublicId accountId,
                                                    PublishedAgreementQueryPort agreements, Instant now) {
        Objects.requireNonNull(inputs, "consents");
        if (inputs.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "缺少协议同意信息：注册必须同意用户服务协议与隐私政策（consents 不能为空）");
        }
        Set<String> seen = new LinkedHashSet<>();
        for (int index = 0; index < inputs.size(); index++) {
            ConsentInput input = inputs.get(index);
            if (!CONSENTABLE_KEYS.contains(input.docKey())) {
                throw ErrorCode.VALIDATION_FAILED.of(
                        "consents[" + index + "] " + input.docKey() + "：不是可同意的协议键（"
                                + String.join(" / ", CONSENTABLE_KEYS) + "）");
            }
            if (!seen.add(input.docKey())) {
                throw ErrorCode.VALIDATION_FAILED.of(
                        "consents[" + index + "] " + input.docKey() + "：重复条目，同一协议只提交一条");
            }
        }
        for (String required : REGISTRATION_REQUIRED) {
            if (!seen.contains(required)) {
                throw ErrorCode.VALIDATION_FAILED.of(
                        "consents 缺少必同意协议：" + required + "（注册必须同意用户服务协议与隐私政策）");
            }
        }
        List<ConsentRecord> records = new java.util.ArrayList<>(inputs.size());
        for (int index = 0; index < inputs.size(); index++) {
            records.add(validatedRecord(inputs.get(index), tenantId, accountId, agreements, now,
                    "consents[" + index + "]"));
        }
        return List.copyOf(records);
    }

    /**
     * 再同意链路（登录态）：校验单条并构建待落库的同意事实。
     *
     * @param label 错误消息前缀（调用方上下文，如 "consent"）
     */
    static ConsentRecord validateSingle(ConsentInput input, long tenantId, PublicId accountId,
                                        PublishedAgreementQueryPort agreements, Instant now, String label) {
        Objects.requireNonNull(input, "consent");
        if (!CONSENTABLE_KEYS.contains(input.docKey())) {
            throw ErrorCode.VALIDATION_FAILED.of(label + " " + input.docKey()
                    + "：不是可同意的协议键（" + String.join(" / ", CONSENTABLE_KEYS) + "）");
        }
        return validatedRecord(input, tenantId, accountId, agreements, now, label);
    }

    /** 单条共性校验：docKey 对应协议必须处于 PUBLISHED 且版本与提交值一致。 */
    private static ConsentRecord validatedRecord(ConsentInput input, long tenantId, PublicId accountId,
                                                 PublishedAgreementQueryPort agreements, Instant now,
                                                 String label) {
        PublishedAgreementSnapshot published = agreements.findPublished(input.docKey())
                .orElseThrow(() -> ErrorCode.VALIDATION_FAILED.of(label + " " + input.docKey()
                        + "：协议不存在或未发布（PUBLISHED 才可同意）"));
        if (!published.version().equals(input.version())) {
            throw ErrorCode.VALIDATION_FAILED.of(label + " " + input.docKey() + "：提交版本 "
                    + input.version() + " 与当前发布版 " + published.version() + " 不符，请刷新协议后重新同意");
        }
        return new ConsentRecord(PublicId.random(), tenantId, accountId,
                input.docKey(), input.version(), now);
    }
}
