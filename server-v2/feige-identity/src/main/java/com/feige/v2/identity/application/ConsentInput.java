package com.feige.v2.identity.application;

import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 一次协议同意的输入（V-20 同意闭环）：docKey + 本次同意的协议版本号。
 *
 * <p>版本必须与 {@code GET /api/v2/agreements/consents-required} 下发的当前 PUBLISHED 版本
 * 一致；客户端不得自造。与「协议正文页」的 docKey 同一字符串约定（USER_AGREEMENT /
 * PRIVACY_POLICY / RIDER_AGREEMENT；MEMBERSHIP_AGREEMENT 二期接入时再扩）。
 */
public record ConsentInput(String docKey, String version) {

    public ConsentInput {
        DomainGuard.requireText(docKey, ErrorCode.VALIDATION_FAILED, "同意协议键 docKey");
        DomainGuard.requireText(version, ErrorCode.VALIDATION_FAILED, "同意协议版本 version");
    }
}
