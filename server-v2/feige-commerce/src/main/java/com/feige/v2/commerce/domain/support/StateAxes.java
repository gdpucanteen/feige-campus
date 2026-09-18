package com.feige.v2.commerce.domain.support;

import java.util.Map;

import com.feige.v2.kernel.id.PublicId;

/**
 * 聚合对外暴露的"状态轴快照"契约：审计写入只需要各轴的名字，不需要知道聚合的内部结构，
 * 避免审计值与实际状态由两处代码各自拼写而产生漂移。
 */
public interface StateAxes {

    String AXIS_ORDER = "order";
    String AXIS_PAYMENT = "payment";
    String AXIS_SHIPPING = "shipping";
    String AXIS_ESCROW = "escrow";
    String AXIS_SETTLEMENT = "settlement";

    String aggregateType();

    PublicId aggregateId();

    long tenantId();

    long version();

    /** 轴名到当前状态名；缺失轴表示该聚合不建模这一事实。 */
    Map<String, String> axes();
}
