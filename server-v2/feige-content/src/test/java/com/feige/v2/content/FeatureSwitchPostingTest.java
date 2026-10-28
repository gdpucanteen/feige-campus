package com.feige.v2.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.config.ContentPolicyConfiguration;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 发帖总开关（forum_setting {@code content.postingEnabled}）真实生效核验：
 * 改配置 → 经装配 Supplier 每次请求读取 → publish/repost 在落库前如实拒绝或放行。
 *
 * <p>不是"存了没人读"的假开关：0 时 publish 必须抛 CONFLICT 且不落任何内容；1 时必须放行落库。
 */
@DisplayName("content.postingEnabled 开关真实控制发帖")
class FeatureSwitchPostingTest {

    private static final PublicId ALICE = PublicId.parse("01991306-7c39-7000-8000-000000000101");

    private static ContentPolicyConfiguration policy(int postingEnabled) {
        return new ContentPolicyConfiguration(20, 50, Duration.ofMinutes(5), Duration.ofMinutes(2),
                120, Duration.ofDays(7), 20, 0, "ON", postingEnabled);
    }

    @Test
    @DisplayName("0=发帖被拒且不落库；1=放行落库")
    void postingToggleGuardsPublish() {
        ContentFixtures.World world = new ContentFixtures.World();
        AtomicReference<ContentPolicyConfiguration> settings = new AtomicReference<>(policy(1));
        ContentApplicationService service = new ContentApplicationService(world.contents, world.authors,
                world.media, world.idempotency, world.events, world.notifications, world.policies,
                world.accessPolicy, world.keys, world.cache, world.outlets, settings::get, world.time,
                UnitOfWork.passthrough());

        ContentFixtures.CommandFixture writer = new ContentFixtures.CommandFixture(ALICE, ActorRole.STUDENT,
                ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A,
                "post" + System.nanoTime());

        // 关闭发帖 → 在机审/事务之前如实拒绝，不落库
        settings.set(policy(0));
        int before = world.contents.size();
        assertThatThrownBy(() -> service.publish(writer.context(), new ContentCommands.Publish(ContentType.POST,
                PublicId.parse(ContentFixtures.BOARD_ID), null, List.of(), "被关闭时不该发出",
                List.of(), com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC,
                false, null, null)))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThat(world.contents.size()).isEqualTo(before);

        // 重新开启 → 放行落库（真实差异：进入 publishInTx 并落一条内容）
        settings.set(policy(1));
        world.authors.registerIfAbsent(ALICE, "作者-ALICE", ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED);
        PublicId id = service.publish(writer.context(), new ContentCommands.Publish(ContentType.POST,
                PublicId.parse(ContentFixtures.BOARD_ID), null, List.of(), "开启后正常发帖",
                List.of(), com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC,
                false, null, null)).contentId();
        assertThat(id).isNotNull();
    }
}
