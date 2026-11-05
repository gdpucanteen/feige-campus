package com.feige.v2.identity.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.contracts.platform.PublishedAgreementSnapshot;

/**
 * 协议文档「当前已发布版本」查询端口（V-20 同意闭环）。
 *
 * <p>跨上下文只读先例（依赖规则 R3）：端口声明在消费方上下文（identity），返回
 * {@code contracts.platform.PublishedAgreementSnapshot} 读模型，jOOQ 适配器落在
 * feige-infrastructure（读 platform 的 {@code agreement_document} 表）——identity 模块
 * 自身不出现任何 platform 类型。
 *
 * <p>只读：不暴露状态机迁移或改写能力（那些属于 platform 的 {@code AgreementService}）。
 */
public interface PublishedAgreementQueryPort {

    /**
     * 取协议当前 PUBLISHED 版本；未登记的 docKey、DRAFT、OFFLINE 一律 empty——
     * 与 C 端公开读同一可见性口径（不向调用者泄漏草稿存在）。
     */
    Optional<PublishedAgreementSnapshot> findPublished(String docKey);

    /** 批量取（注册校验一次拿全）；返回顺序按 docKey 字典序，缺席键不出现在结果里。 */
    List<PublishedAgreementSnapshot> findPublishedAll(List<String> docKeys);
}
