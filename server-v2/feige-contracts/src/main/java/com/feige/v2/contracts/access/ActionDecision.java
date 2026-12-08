package com.feige.v2.contracts.access;

/** CONTINUE 表示继续领域校验。单独的学校判定不能证明对象、交易或对方允许。 */
public record ActionDecision(String action, Outcome outcome, BusinessAction.Baseline baseline, long policyVersion) {
    public enum Outcome { CONTINUE, DENIED, UNAVAILABLE, USER_SANCTION_DENIED }
}
