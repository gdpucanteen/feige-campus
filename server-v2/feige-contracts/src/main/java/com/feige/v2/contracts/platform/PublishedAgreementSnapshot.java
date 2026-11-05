package com.feige.v2.contracts.platform;

import java.util.Objects;

/**
 * 协议/政策文档的已发布快照（只读读模型，V-20 同意闭环）。
 *
 * <p>跨上下文只读查询的返回形状（先例：{@code contracts.identity.AuthorSnapshot}）：身份上下文
 * 在注册/再同意链路里校验「用户提交的 version = 该协议当前 PUBLISHED 版本」时经
 * identity 侧查询端口取得；identity 不得依赖 platform 的实现类（依赖规则 R3，
 * {@code V2ModuleArchitectureTest#contextsStayIsolated} 钉住）。
 *
 * <p>只携带校验所需的最小事实：doc_key + 当前 PUBLISHED 版本号。标题/正文等展示面
 * 由 platform 上下文自己的公开读接口下发，不进本读模型。
 *
 * @param docKey  协议键（USER_AGREEMENT / PRIVACY_POLICY / RIDER_AGREEMENT / MEMBERSHIP_AGREEMENT）
 * @param version 当前 PUBLISHED 版本号（对外展示的文案版本，如 v1.0；非乐观锁）
 */
public record PublishedAgreementSnapshot(String docKey, String version) {

    public PublishedAgreementSnapshot {
        Objects.requireNonNull(docKey, "docKey");
        Objects.requireNonNull(version, "version");
    }
}
