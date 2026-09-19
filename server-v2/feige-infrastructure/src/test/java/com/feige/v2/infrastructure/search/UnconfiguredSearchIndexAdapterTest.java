package com.feige.v2.infrastructure.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.content.domain.SearchPolicyFilter;
import com.feige.v2.content.domain.SearchableContent;
import com.feige.v2.content.port.SearchIndexPort;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 拒绝式检索的契约：upsert/search 在未配置 ES 时显式 CAPABILITY_NOT_CONFIGURED(10_008)，
 * delete 是安全空操作（upsert 恒抛 ⇒ 索引里不可能有文档）。
 */
class UnconfiguredSearchIndexAdapterTest {

    private final UnconfiguredSearchIndexAdapter adapter = new UnconfiguredSearchIndexAdapter();

    @Test
    @DisplayName("upsert/search 显式拒绝：稳定错误码 10_008，不把'没配置'伪装成'搜不到'")
    void upsertAndSearchRefuseWithStableCode() {
        SearchableContent document = new SearchableContent(PublicId.random().value(), 7L, 1L, "PUBLISHED",
                "SCHOOL_ONLY", PublicId.random().value(), false, true, false, null, "摘要", 10,
                null, List.of(), Instant.now(), Instant.now());
        SearchPolicyFilter filter = SearchPolicyFilter.forViewer(
                com.feige.v2.contracts.access.ViewerAccess.anonymous(7L, 0L),
                com.feige.v2.content.domain.SchoolAccessPolicy.off(7L, Instant.now()));

        V2Exception upsertError = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> adapter.upsert(document), V2Exception.class);
        V2Exception searchError = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> adapter.search(new SearchIndexPort.Query(7L, "流星雨", null, null, 20), filter),
                V2Exception.class);

        assertThat(upsertError.errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
        assertThat(upsertError.detail()).contains("upsert");
        assertThat(searchError.errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED);
        assertThat(searchError.httpStatus()).isEqualTo(503);
        assertThat(searchError.detail()).contains("search");
    }

    @Test
    @DisplayName("delete 安全空操作：内容删除/下架不被未配置的 ES 阻断")
    void deleteIsSafeNoOp() {
        assertThatCode(() -> adapter.delete(PublicId.random())).doesNotThrowAnyException();
    }
}
