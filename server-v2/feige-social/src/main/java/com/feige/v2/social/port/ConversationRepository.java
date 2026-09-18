package com.feige.v2.social.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.Conversation;

/**
 * 会话仓储端口。
 *
 * <p>{@link #findBetween} 必须走 (participant_a, participant_b) 规范化后的唯一索引，
 * 否则同一对用户会开出两个会话，未读位点与路由状态各说各话。
 */
public interface ConversationRepository {

    void insert(Conversation conversation);

    void update(Conversation conversation, long expectedLockVersion);

    Optional<Conversation> findById(PublicId conversationId);

    Optional<Conversation> findBetween(PublicId first, PublicId second, long tenantId);

    CursorPage<Conversation> pageOf(PublicId participantId, long tenantId, String cursor, int limit);
}
