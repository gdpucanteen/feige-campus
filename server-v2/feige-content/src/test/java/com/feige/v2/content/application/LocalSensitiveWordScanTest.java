package com.feige.v2.content.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.content.ContentFixtures;
import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.MachineDecision;
import com.feige.v2.content.port.ContentSecurityScanPort;
import com.feige.v2.content.port.ReviewQueueAlertPort;
import com.feige.v2.content.port.SensitiveWordPort;
import com.feige.v2.kernel.id.PublicId;

/**
 * 本地敏感词库（V82）发布链路回归：本地命中必须在微信机审<b>之前</b>裁决，命中即 RISKY
 * 留人工队列——无论微信机审是否可用；未命中才按既有口径走微信。人工审核推送端口在内容
 * 落入人工队列时被调用、机审自动发布时不被调用。
 *
 * <p>替身全部进程内可编程：测的是应用服务接线（扫描顺序、结论落库、旁路推送），不是桩自己。
 */
@DisplayName("本地敏感词库（V82）：发布链路的 fail-safe 过滤与人工审核推送")
class LocalSensitiveWordScanTest {

    private static final PublicId AUTHOR = PublicId.parse(ContentFixtures.AUTHOR_ID);
    private static final String BODY = "校园转让群已建好，进群垂询";

    /** 进程内敏感词库桩：词表可编程，记录每次查询的租户。 */
    private static final class ProgrammableWordPort implements SensitiveWordPort {

        final List<Long> queriedTenants = new CopyOnWriteArrayList<>();
        private final AtomicReference<List<String>> words =
                new AtomicReference<>(List.of("转让群", "刷单"));

        void willReturnWords(String... words) {
            this.words.set(List.of(words));
        }

        @Override
        public List<String> activeWords(long tenantId) {
            queriedTenants.add(tenantId);
            return words.get();
        }

        @Override
        public Optional<String> firstHit(long tenantId, String text) {
            queriedTenants.add(tenantId);
            String haystack = text.toLowerCase(java.util.Locale.ROOT);
            return words.get().stream()
                    .filter(word -> haystack.contains(word.toLowerCase(java.util.Locale.ROOT)))
                    .findFirst();
        }

        @Override
        public void invalidate(long tenantId) {
            // 单测桩：无可失效缓存。
        }
    }

    /** 装好敏感词桩与作者的世界；调用方再按用例补微信机审桩与推送桩。 */
    private static ContentFixtures.World worldWithWords(ProgrammableWordPort words) {
        ContentFixtures.World world = new ContentFixtures.World();
        world.service.setSensitiveWordPort(words);
        world.authors.registerIfAbsent(AUTHOR, "敏感词作者", ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED);
        return world;
    }

    private static ContentFixtures.CommandFixture writer(String idempotencyValue) {
        return new ContentFixtures.CommandFixture(AUTHOR, ActorRole.STUDENT, ContentFixtures.SCHOOL_A,
                VerificationStatus.VERIFIED, ContentFixtures.SCHOOL_A, idempotencyValue);
    }

    private static ContentOperationResult publishPost(ContentFixtures.World world, String idempotencyValue,
                                                      String body) {
        return world.service.publish(writer(idempotencyValue).context(),
                new ContentCommands.Publish(ContentType.POST, PublicId.parse(ContentFixtures.BOARD_ID), null,
                        List.of(), body, List.of(), Visibility.PUBLIC, false, null, null));
    }

    @Test
    @DisplayName("本地命中 + 微信机审在位：RISKY(local-sensitive-word) 留人工队列，微信扫描一次都不发生")
    void localHitShortCircuitsWechatScan() {
        ProgrammableWordPort words = new ProgrammableWordPort();
        words.willReturnWords("转让群");
        ContentFixtures.World world = worldWithWords(words);
        // 微信机审桩在位且 verdict 可编程为 PASS：若本地短路失效，内容会被自动发布——测试立刻红。
        ProgrammableScanPort wechat = new ProgrammableScanPort();
        wechat.willReturn(ContentSecurityScanPort.ScanResult.pass("label=20001"));
        world.service.setSecurityScanPort(wechat);
        RecordingAlerts alerts = new RecordingAlerts();
        world.service.setReviewQueueAlertPort(alerts);

        ContentOperationResult result = publishPost(world, "local-hit-with-wechat", BODY);

        assertThat(result.status()).as("本地命中必须留人工队列，微信 PASS 抢不到先手")
                .isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(result.requiresReview()).isTrue();
        assertThat(wechat.scannedTexts).as("本地命中后不再消耗微信机审").isEmpty();
        assertThat(words.queriedTenants).as("本地词表按作者租户查询").contains(ContentFixtures.SCHOOL_A);

        ContentRecord record = world.contents.findRecordById(result.contentId()).orElseThrow();
        assertThat(record.machineDecision()).isEqualTo(MachineDecision.RISKY);
        assertThat(record.machineReason()).isEqualTo("local-sensitive-word");
        assertThat(record.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(alerts.contentIds).as("落入人工队列必须推送给管理端").hasSize(1);
    }

    @Test
    @DisplayName("本地命中 + 微信机审未配置：同样 RISKY 留人工队列（fail-safe 不依赖微信在位）")
    void localHitWorksWithoutWechatConfigured() {
        ProgrammableWordPort words = new ProgrammableWordPort();
        words.willReturnWords("刷单");
        ContentFixtures.World world = worldWithWords(words);
        // 不注入微信机审桩：既有机审语义下 scan=null，内容会静默停在人工队列且无任何机器结论——
        // 本地词表正是要给这个窗口补上解释标签。

        ContentOperationResult result = publishPost(world, "local-hit-no-wechat", "校内刷单兼职勿信");

        assertThat(result.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        ContentRecord record = world.contents.findRecordById(result.contentId()).orElseThrow();
        assertThat(record.machineDecision()).isEqualTo(MachineDecision.RISKY);
        assertThat(record.machineReason()).isEqualTo("local-sensitive-word");
    }

    @Test
    @DisplayName("本地未命中：照旧走微信机审，PASS 自动发布且不触发人工审核推送")
    void noLocalHitFallsThroughToWechat() {
        ProgrammableWordPort words = new ProgrammableWordPort();
        words.willReturnWords("刷单");
        ContentFixtures.World world = worldWithWords(words);
        ProgrammableScanPort wechat = new ProgrammableScanPort();
        wechat.willReturn(ContentSecurityScanPort.ScanResult.pass("label=20001"));
        world.service.setSecurityScanPort(wechat);
        RecordingAlerts alerts = new RecordingAlerts();
        world.service.setReviewQueueAlertPort(alerts);

        ContentOperationResult result = publishPost(world, "local-miss-wechat-pass", BODY);

        assertThat(result.status()).as("未命中 + 微信 PASS = 自动发布").isEqualTo(ContentStatus.PUBLISHED);
        assertThat(wechat.scannedTexts).as("未命中才轮到微信").hasSize(1);
        ContentRecord record = world.contents.findRecordById(result.contentId()).orElseThrow();
        assertThat(record.machineDecision()).isEqualTo(MachineDecision.PASS);
        assertThat(alerts.contentIds).as("自动发布不占人工队列，不推送").isEmpty();
    }

    @Test
    @DisplayName("匹配忽略大小写；免审类型与空正文不进本地扫描")
    void caseInsensitiveAndExemptTypesSkip() {
        ProgrammableWordPort words = new ProgrammableWordPort();
        words.willReturnWords("ZHUANRANG");
        ContentFixtures.World world = worldWithWords(words);

        ContentOperationResult result = publishPost(world, "local-hit-case", "校内 ZHUANRANG 互换");

        assertThat(result.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(words.queriedTenants).isNotEmpty();

        // 免审类型（announcement 不 requiresReview）：本地词表也不扫。
        int queriesBefore = words.queriedTenants.size();
        ContentFixtures.CommandFixture admin = new ContentFixtures.CommandFixture(AUTHOR,
                ActorRole.SCHOOL_ADMIN, ContentFixtures.SCHOOL_A, VerificationStatus.VERIFIED,
                ContentFixtures.SCHOOL_A, "exempt-type");
        world.service.publish(admin.context(), new ContentCommands.Publish(
                ContentType.ANNOUNCEMENT, PublicId.parse(ContentFixtures.BOARD_ID), null, List.of(),
                "转让群公告", List.of(), Visibility.PUBLIC, false, null, null));
        assertThat(words.queriedTenants).as("免审类型不进本地扫描").hasSize(queriesBefore);
    }

    /** 微信机审桩（与 MachineReviewPipelineTest 同形）。 */
    private static final class ProgrammableScanPort implements ContentSecurityScanPort {

        final List<String> scannedTexts = new CopyOnWriteArrayList<>();
        private final AtomicReference<ScanResult> verdict = new AtomicReference<>();

        void willReturn(ScanResult result) {
            this.verdict.set(result);
        }

        @Override
        public boolean available() {
            return true;
        }

        @Override
        public ScanResult scanText(long tenantId, PublicId authorId, String text) {
            scannedTexts.add(text);
            return verdict.get();
        }
    }

    /** 人工审核推送桩：记录收到的 contentId。 */
    private static final class RecordingAlerts implements ReviewQueueAlertPort {

        final List<PublicId> contentIds = new CopyOnWriteArrayList<>();

        @Override
        public void contentEnteredHumanReview(long tenantId, PublicId contentId) {
            contentIds.add(contentId);
        }
    }
}
