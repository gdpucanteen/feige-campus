package com.feige.v2.content.domain;

/**
 * 机审（微信 msg_sec_check）结论事实：随内容固化，之后人工审核结论独立落
 * {@link ReviewRecord}——机审通过自动发布的内容同样带 APPROVED 审核行（证据类型 AUTO_MODEL），
 * 两者一起才能解释"这条内容为什么当时是公开的"。
 */
public enum MachineDecision {

    /** 机审通过：内容已由系统按 AUTO_MODEL 证据自动发布。 */
    PASS,
    /** 微信侧疑似/不确定（suggest）：转人工队列，机器不替人做决定。 */
    RISKY,
    /** 扫描未执行或失败（能力未配置、无 openid 绑定、微信侧报错）：显式降级进人工队列。 */
    ERROR
}
