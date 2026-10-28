package com.feige.v2.content.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

class ContentListQueryTest {

    private static final long T = 71L;

    @Test
    void rejectsNullScopeAndBadTenantAndLimit() {
        assertThatThrownBy(() -> new ContentListQuery(null, T, null, null, null, "c", 20, false))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> new ContentListQuery(ContentListQuery.Scope.FEED, -1, null, null, null, "c", 20, false))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> new ContentListQuery(ContentListQuery.Scope.FEED, T, null, null, null, "c", 0, false))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> new ContentListQuery(ContentListQuery.Scope.FEED, T, null, null, null, "c", 101, false))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    void scopeRequiredFieldsAreEnforced() {
        PublicId author = PublicId.random();
        PublicId board = PublicId.random();
        PublicId topic = PublicId.random();
        PublicId thread = PublicId.random();

        assertThatThrownBy(() -> ContentListQueryTest.authorHomeBroken(T))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> new ContentListQuery(ContentListQuery.Scope.BOARD, T, null, null, null, "c", 20, false))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> new ContentListQuery(ContentListQuery.Scope.TOPIC, T, null, null, null, "c", 20, false))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> new ContentListQuery(ContentListQuery.Scope.THREAD, T, null, null, null, "c", 20, false))
                .isInstanceOf(V2Exception.class);
        // non-thread scope must not carry threadRootId
        assertThatThrownBy(() -> new ContentListQuery(ContentListQuery.Scope.FEED, T, null, null, null, thread, "c", 20, false, null))
                .isInstanceOf(V2Exception.class);
    }

    private static ContentListQuery authorHomeBroken(long tenantId) {
        return new ContentListQuery(ContentListQuery.Scope.AUTHOR_HOME, tenantId, null, null, null, "c", 20, false);
    }

    @Test
    void factoryMethodsBuildValidQueries() {
        PublicId author = PublicId.random();
        PublicId thread = PublicId.random();
        PublicId topic = PublicId.random();

        assertThat(ContentListQuery.feed(T, "c", 20).scope()).isEqualTo(ContentListQuery.Scope.FEED);
        assertThat(ContentListQuery.feed(T, "c", 20, ContentType.PHOTO).kind()).isEqualTo(ContentType.PHOTO);
        assertThat(ContentListQuery.authorHome(T, author, "c", 20).scope()).isEqualTo(ContentListQuery.Scope.AUTHOR_HOME);
        assertThat(ContentListQuery.following(T, author, "c", 20).authorId()).isEqualTo(author);
        assertThat(ContentListQuery.thread(T, thread, "c", 20).threadRootId()).isEqualTo(thread);
        assertThat(ContentListQuery.topic(T, topic, "c", 20).topicId()).isEqualTo(topic);
        assertThat(ContentListQuery.hot(T, "c", 20).scope()).isEqualTo(ContentListQuery.Scope.HOT);
        assertThat(ContentListQuery.reviewQueue(T, "c", 20).scope()).isEqualTo(ContentListQuery.Scope.REVIEW_QUEUE);
    }
}
