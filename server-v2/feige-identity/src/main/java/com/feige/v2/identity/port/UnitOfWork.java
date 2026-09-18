package com.feige.v2.identity.port;

import java.util.function.Supplier;

/**
 * 应用层的显式事务边界端口：跨多张表的写必须同提交同回滚。
 *
 * <p>存在理由：register 的 account → credential → membership 三步写若没有同一事务，
 * 中间崩溃留下的"有账号没凭据"死号会让登录名被 {@code identifierTaken} 永久占住——
 * 这是资金/账号级的资损面，靠"事后清扫"兜底不如让半成品根本无法产生。
 *
 * <p>实现契约：action 内抛出的任何异常必须先回滚再<b>原样</b>穿透（禁止吞掉、禁止包装成
 * 框架异常掩盖 {@code ErrorCode}）；同一工作单元内的仓储语句必须真实地共享同一事务。
 */
public interface UnitOfWork {

    /** 在同一事务内执行 action；正常返回即提交，抛异常即回滚并原样上抛。 */
    <T> T inTransaction(Supplier<T> action);

    /**
     * 无事务边界的退化实现：<b>只允许</b>出现在内存测试台里。
     * 生产装配必须提供 {@code JooqUnitOfWork}，否则"注册原子性"退化为顺序写。
     */
    static UnitOfWork passthrough() {
        return Passthrough.INSTANCE;
    }

    /** 退化实现：直接执行，不提供任何回滚能力。 */
    final class Passthrough implements UnitOfWork {

        private static final Passthrough INSTANCE = new Passthrough();

        private Passthrough() {
        }

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            return action.get();
        }
    }
}
