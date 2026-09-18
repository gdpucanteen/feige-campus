package com.feige.v2.money.application;

import java.security.SecureRandom;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * V2 标识发生器：UUIDv7 的时间部分取自 {@link TimeProvider}，而不是系统时钟。
 *
 * <p>为什么单独一个类：领域层禁止 {@code Instant.now()}，分录 ID 又必须可排序；
 * 把两者绑在一起可保证"分录顺序即业务时间顺序"，重放与对账才可比。
 */
public final class MoneyIdGenerator {

    private final TimeProvider time;
    private final SecureRandom random;

    public MoneyIdGenerator(TimeProvider time, SecureRandom random) {
        this.time = Objects.requireNonNull(time, "time");
        this.random = Objects.requireNonNull(random, "random");
    }

    public PublicId next() {
        return PublicId.random(time.now().toEpochMilli(), random);
    }
}
