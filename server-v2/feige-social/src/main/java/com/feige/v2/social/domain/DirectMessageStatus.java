package com.feige.v2.social.domain;

/** 私信消息状态。REVOKED 只改变可见性，不删除事实。 */
public enum DirectMessageStatus {

    SENT,
    DELIVERED,
    READ,
    REVOKED;

    public boolean countsAsUnread() {
        return this == SENT || this == DELIVERED;
    }

    public boolean visibleBodyToParticipants() {
        return this != REVOKED;
    }
}
