package com.feige.v2.architecture.illegalfixture.domain;

/**
 * 故意违规的架构测试夹具：领域对象直接持有 jOOQ {@code DSLContext}。
 *
 * <p>它只用于证明 {@code V2ModuleArchitectureTest} 的规则真的会拦截违规，而不是空转通过；
 * 本类位于 src/test 下，不会进入任何生产构件。
 */
@SuppressWarnings("unused")
public class FakeAggregate {

    private final org.jooq.DSLContext context;

    public FakeAggregate(org.jooq.DSLContext context) {
        this.context = context;
    }

    public Object load(String table) {
        return context.fetchOne(table);
    }
}
