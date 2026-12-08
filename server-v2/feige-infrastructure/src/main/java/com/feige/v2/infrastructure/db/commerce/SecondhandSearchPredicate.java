package com.feige.v2.infrastructure.db.commerce;

import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;

/** Both marketplace and aggregate search apply the same school rules before paging. */
public final class SecondhandSearchPredicate {
    private SecondhandSearchPredicate() {
    }

    public static Condition matches(DSLContext db, long tenantId, String keyword, Field<String> title,
                                    Field<String> category) {
        Condition literal = title.likeIgnoreCase(likePattern(keyword.strip()), '!');
        return JooqSecondhandGlobalSettingRepository.activeSearchAlias(db, tenantId, keyword)
                .map(rule -> literal.or(switch (rule.kind()) {
                    case TITLE -> title.likeIgnoreCase(likePattern(rule.value()), '!');
                    case CATEGORY -> category.eq(rule.value());
                }))
                .orElse(literal);
    }

    private static String likePattern(String value) {
        return "%" + value.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
