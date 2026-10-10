package com.feige.v2.identity.port;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.feige.v2.identity.domain.AccountSecurityQuestion;
import com.feige.v2.kernel.id.PublicId;

/**
 * 账号密保问答仓储端口（实现在 feige-infrastructure）。
 *
 * <p>登记是<b>整体替换</b>语义：一次提交覆盖该账号的全部题目集（题目与答案一起换），
 * 由调用方包在 {@link com.feige.v2.kernel.tx.UnitOfWork} 里，删除与插入同事务提交——
 * 中间态（题目删了答案还在）会让作答判定出现"半套密保"的裂缝。
 */
public interface SecurityQuestionRepository {

    List<AccountSecurityQuestion> findByAccount(PublicId accountId);

    /** 整体替换：先删后插必须与调用方的事务边界一致。 */
    void replaceAll(PublicId accountId, List<AccountSecurityQuestion> questions);

    final class InMemory implements SecurityQuestionRepository {

        private final Map<PublicId, List<AccountSecurityQuestion>> rows = new LinkedHashMap<>();

        @Override
        public List<AccountSecurityQuestion> findByAccount(PublicId accountId) {
            return List.copyOf(rows.getOrDefault(accountId, List.of()));
        }

        @Override
        public void replaceAll(PublicId accountId, List<AccountSecurityQuestion> questions) {
            rows.put(accountId, List.copyOf(new ArrayList<>(questions)));
        }
    }
}
