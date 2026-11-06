package com.feige.v2.social;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.application.CommentApplicationService;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.config.SocialOperationSettings;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 评论/私信总开关（forum_setting {@code social.commentingEnabled} / {@code social.dmEnabled}）
 * 真实生效核验：改配置 → comment.write / dm.open 在事务、幂等占有、落库之前如实拒绝。
 * 闸是命令方法第一行，关闭态任何调用都先抛 CONFLICT。
 */
@DisplayName("social 评论/私信开关真实控制入口")
class FeatureSwitchSocialTest {

    private static SocialOperationSettings settings(int commentingEnabled, int dmEnabled) {
        return new SocialOperationSettings(20, 10, 3, Duration.ofMinutes(5), Duration.ofDays(90),
                50, 5, 0, 0, 0, commentingEnabled, dmEnabled);
    }

    @Test
    @DisplayName("评论 0=拒绝；私信 0=拒绝")
    void commentAndDmToggle() {
        SocialFixtures.World world = new SocialFixtures.World();
        AtomicReference<SocialOperationSettings> live = new AtomicReference<>(settings(1, 1));

        CommentApplicationService commentService = new CommentApplicationService(world.comments,
                world.contentAccess, world.actors, world.idempotency, world.notificationService,
                (tenantId, actorId, mediaIds) -> { }, live::get, world.time, UnitOfWork.passthrough(),
                world.userBlockService);

        DirectMessageApplicationService dmService = new DirectMessageApplicationService(world.conversations,
                world.messages, world.contentAccess, world.contentSummaries, world.realtime, world.actors,
                world.notificationService, world.events, live::get, world.time, world.privacySettingsService,
                world.userBlockService, world.restrictService, world.follows, world.prefs,
                UnitOfWork.passthrough());

        // 关闭评论 → write() 第一行闸抛 CONFLICT（不触事务/落库）
        live.set(settings(0, 1));
        assertThatThrownBy(() -> commentService.post(null, null, null, false, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);

        // 关闭私信 → open() 第一行闸抛 CONFLICT
        live.set(settings(1, 0));
        assertThatThrownBy(() -> dmService.open(null, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }
}
