package com.feige.v2.platform.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.search.IndexBuildRun;

/**
 * {@code search_index_build_run} 仓储端口（GLOBAL 表：索引构建是平台级运维记录）。
 *
 * <p>列对应（V6__search_and_read_models.sql）：{@code id / index_name / alias_name / mapping_version /
 * phase / state / cursor_content_id / docs_expected / docs_indexed / docs_mismatched / started_at /
 * finished_at / operator_id}。重建必须可断点续跑，因此游标持久化在这里。
 */
public interface SearchBuildRunRepository {

    void append(IndexBuildRun run);

    boolean update(IndexBuildRun run, long expectedVersion);

    Optional<IndexBuildRun> findById(PublicId id);

    /** 同一 {@code (index_name, phase)} 的最新一次执行，用于判断是否已有重建在跑。 */
    Optional<IndexBuildRun> latest(String indexName, String phase);

    /** RUNNING 状态的构建（用于并发保护：同一别名不允许两个重建同时 swap）。 */
    Optional<IndexBuildRun> running(String aliasName, String phase);
}
