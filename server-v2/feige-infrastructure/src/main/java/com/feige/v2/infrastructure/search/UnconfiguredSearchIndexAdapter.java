package com.feige.v2.infrastructure.search;

import java.util.List;

import com.feige.v2.content.domain.SearchPolicyFilter;
import com.feige.v2.content.domain.SearchableContent;
import com.feige.v2.content.port.SearchIndexPort;
import com.feige.v2.kernel.id.PublicId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link SearchIndexPort} 的**拒绝式**实现：当前环境没有接入 Elasticsearch 时的 fail-closed。
 * 照 {@code identity} 的 {@code UnconfiguredVerificationEvidenceAdapter}：
 * {@code search} 显式返回 {@code CAPABILITY_NOT_CONFIGURED}(10_008)，绝不假装"没有命中"。
 *
 * <p>为什么 search 抛而不是返回空列表：空列表和"没有匹配"是同一句话，用户会把"功能没配"
 * 读成"搜不到"，问题会被埋到有人真正需要搜索的那天。503 + 稳定错误码把配置缺口显式化。
 *
 * <p>{@link #delete} 是唯一的例外（照 {@code schedulePurge} 先例）：本适配器存在期间
 * {@code upsert} 恒抛，索引里不可能有需要删除的文档；删除是安全空操作，
 * 不需要为它阻断内容下架/删除流程。
 *
 * <p><b>待接真 ES</b>：实现 {@code EsSearchIndexAdapter}（{@code upsert} 写
 * {@code content_v2} 索引、{@code search} 把 {@link SearchPolicyFilter} 翻译成 bool filter
 * 子句执行"查询前过滤"——{@code excludeGated}/{@code requiredVerificationSchoolId} 一个都
 * 不能省，空 filter 与"不过滤"必须可区分），装配处用带 {@code @Primary} 的真实现替换本类。
 * 启用方式：配置 ES 地址与账号并在装配中按开关选择真实现（如 {@code FEIGE_V2_SEARCH=es}）；
 * V6 的 {@code search_document_content}（MySQL 镜像）可作降级检索源，但必须复用同一
 * {@link SearchPolicyFilter}，否则两条链路的可见范围会分叉。
 */
public final class UnconfiguredSearchIndexAdapter implements SearchIndexPort {

    private static final Logger log = LoggerFactory.getLogger(UnconfiguredSearchIndexAdapter.class);
    private static final String WHY = "内容检索需要 Elasticsearch（含查询前策略过滤）；当前环境未配置，"
            + "拒绝搜索而不是返回空结果，避免把'没配置'伪装成'搜不到'";

    static {
        log.warn("SearchIndexPort 使用拒绝式实现：upsert/search 返回 CAPABILITY_NOT_CONFIGURED。"
                + "接入 Elasticsearch 后请替换为真实适配器。");
    }

    @Override
    public void upsert(SearchableContent document) {
        throw refuse("upsert");
    }

    @Override
    public void delete(PublicId contentId) {
        // upsert 恒抛 ⇒ 索引里不可能有该文档；删除是安全空操作（schedulePurge 先例）。
        log.warn("跳过检索索引删除（ES 未配置，索引中不可能存在该文档）: contentId={}", contentId);
    }

    @Override
    public List<PublicId> search(Query query, SearchPolicyFilter filter) {
        // filter 在这里只是签名的一部分（fail-closed 无从执行）；真实现必须把它翻译成 filter 子句。
        throw refuse("search");
    }

    private com.feige.v2.kernel.error.V2Exception refuse(String operation) {
        return com.feige.v2.kernel.error.ErrorCode.CAPABILITY_NOT_CONFIGURED
                .of("内容检索不可用（" + operation + "）：" + WHY);
    }
}
