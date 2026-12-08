package com.feige.v2.web.rest.admin;

import com.feige.v2.kernel.error.ErrorCode;
import java.util.Objects;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Historical generic DM governance routes fail closed; evidence access must be bound to a report case. */
@RestController
@RequestMapping("/api/v2/admin/users")
public class V2AdminDirectMessageController {

    @GetMapping("/{accountId}/dm-conversations")
    public void conversations(@PathVariable String accountId) {
        throw denied(accountId);
    }

    @GetMapping("/{accountId}/dm-messages")
    public void messages(@PathVariable String accountId) {
        throw denied(accountId);
    }

    private static RuntimeException denied(String accountId) {
        Objects.requireNonNull(accountId, "accountId");
        return ErrorCode.ACCESS_DENIED.of("通用账号私信浏览已关闭；请从具体举报案件读取关联证据");
    }
}
