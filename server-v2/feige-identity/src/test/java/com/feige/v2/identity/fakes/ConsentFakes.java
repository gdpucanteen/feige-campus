package com.feige.v2.identity.fakes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.contracts.platform.PublishedAgreementSnapshot;
import com.feige.v2.identity.domain.ConsentRecord;
import com.feige.v2.identity.port.ConsentRepository;
import com.feige.v2.identity.port.PublishedAgreementQueryPort;
import com.feige.v2.kernel.id.PublicId;

/**
 * V-20 同意闭环的内存端口：与真库同语义——uk_user_consent (account_id, doc_key, doc_version)
 * 唯一键裁决插入、读侧不按租户收窄；协议只回显式登记为 PUBLISHED 的键（未登记 = DRAFT/OFFLINE 的
 * 「不可见」语义），版本不符的拒绝行为由 ConsentRules 的单测钉住。
 */
public final class ConsentFakes {

    private ConsentFakes() {
    }

    /** 注册流程必须同意的两条的默认测试版本（与 ConsentRules.REGISTRATION_REQUIRED 对齐）。 */
    public static final String DEFAULT_USER_AGREEMENT_VERSION = "v1.0";
    public static final String DEFAULT_PRIVACY_POLICY_VERSION = "v1.0";

    /** 内存版同意仓储：插入撞 (account, docKey, version) 唯一键返回 false，其余照常。 */
    public static final class InMemoryConsents implements ConsentRepository {

        private final List<ConsentRecord> rows = new ArrayList<>();

        @Override
        public synchronized boolean insert(ConsentRecord record) {
            for (ConsentRecord existing : rows) {
                if (existing.accountId().equals(record.accountId())
                        && existing.docKey().equals(record.docKey())
                        && existing.docVersion().equals(record.docVersion())) {
                    return false;
                }
            }
            rows.add(record);
            return true;
        }

        @Override
        public synchronized List<ConsentRecord> listByAccount(PublicId accountId) {
            return rows.stream()
                    .filter(row -> row.accountId().equals(accountId))
                    .sorted(java.util.Comparator.comparing(ConsentRecord::consentedAt).reversed()
                            .thenComparing(ConsentRecord::docKey))
                    .toList();
        }

        @Override
        public synchronized Optional<ConsentRecord> find(PublicId accountId, String docKey, String docVersion) {
            return rows.stream()
                    .filter(row -> row.accountId().equals(accountId)
                            && row.docKey().equals(docKey) && row.docVersion().equals(docVersion))
                    .findFirst();
        }

        public List<ConsentRecord> all() {
            return List.copyOf(rows);
        }
    }

    /** 内存版「当前已发布版本」查询端口：publish/unpublish 显式改变可见性，版本可调。 */
    public static final class StubPublishedAgreements implements PublishedAgreementQueryPort {

        private final Map<String, String> published = new LinkedHashMap<>();

        public StubPublishedAgreements() {
            published.put(ConsentFakes.userAgreementKey(), DEFAULT_USER_AGREEMENT_VERSION);
            published.put(ConsentFakes.privacyPolicyKey(), DEFAULT_PRIVACY_POLICY_VERSION);
        }

        /** 发布/更新某协议的当前 PUBLISHED 版本（版本升级推送场景的入口）。 */
        public StubPublishedAgreements publish(String docKey, String version) {
            published.put(docKey, version);
            return this;
        }

        /** 下线某协议（之后 findPublished 返回 empty，等价 DRAFT/OFFLINE 不可见）。 */
        public StubPublishedAgreements unpublish(String docKey) {
            published.remove(docKey);
            return this;
        }

        @Override
        public Optional<PublishedAgreementSnapshot> findPublished(String docKey) {
            String version = published.get(docKey);
            return version == null ? Optional.empty()
                    : Optional.of(new PublishedAgreementSnapshot(docKey, version));
        }

        @Override
        public List<PublishedAgreementSnapshot> findPublishedAll(List<String> docKeys) {
            return docKeys.stream()
                    .filter(published::containsKey)
                    .sorted()
                    .map(key -> new PublishedAgreementSnapshot(key, published.get(key)))
                    .toList();
        }
    }

    /** 注册默认同意清单：两条必同意协议 + 测试台默认版本。 */
    public static List<com.feige.v2.identity.application.ConsentInput> registrationConsents() {
        return List.of(
                new com.feige.v2.identity.application.ConsentInput(userAgreementKey(),
                        DEFAULT_USER_AGREEMENT_VERSION),
                new com.feige.v2.identity.application.ConsentInput(privacyPolicyKey(),
                        DEFAULT_PRIVACY_POLICY_VERSION));
    }

    public static String userAgreementKey() {
        return "USER_AGREEMENT";
    }

    public static String privacyPolicyKey() {
        return "PRIVACY_POLICY";
    }

    public static String riderAgreementKey() {
        return "RIDER_AGREEMENT";
    }
}
