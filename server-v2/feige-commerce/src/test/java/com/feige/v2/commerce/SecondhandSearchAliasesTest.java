package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.commerce.domain.policy.SecondhandSearchAliases;
import com.feige.v2.commerce.domain.policy.SecondhandSearchAliases.Kind;
import org.junit.jupiter.api.Test;

class SecondhandSearchAliasesTest {
    @Test
    void aliasUsesSameSpacingRegardlessOfSearchEntryPoint() {
        var rule = new SecondhandSearchAliases.Rule(" ＭＡＴＨ   Book ", Kind.TITLE, "线性代数", null);

        assertThat(rule.alias()).isEqualTo("math book");
        assertThat(SecondhandSearchAliases.normalizeAlias("math book")).isEqualTo(rule.alias());
    }
}
