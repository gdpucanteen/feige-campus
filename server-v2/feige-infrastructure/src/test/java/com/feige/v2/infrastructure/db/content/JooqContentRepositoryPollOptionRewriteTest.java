package com.feige.v2.infrastructure.db.content;

import static com.feige.v2.infrastructure.db.content.ContentRows.BODY;
import static com.feige.v2.infrastructure.db.content.ContentRows.T0;
import static com.feige.v2.infrastructure.db.content.ContentRows.T1;
import static com.feige.v2.infrastructure.db.content.ContentRows.TENANT;
import static com.feige.v2.infrastructure.db.content.ContentRows.TITLE;

import java.util.List;
import java.util.Set;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.port.ContentRepository.PollOptionRow;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 投票选项重写的 ID 保全契约（fullaudit-20261006 D-FA-001）：
 * {@code content_poll_vote.option_id} 引用 {@code content_poll_option} 的主键、计票按 option_id
 * 聚合——update 路径曾把选项"删了重插 + 换全新 UUID"，任何一次审批/置顶/隐藏/编辑都会让
 * 已投的票全部孤儿化。本类钉死三层：选项未变 → 一个字都不动；选项变更 → 未变 label 保留原 ID；
 * 计划器以 label 为选项身份（重排不换 ID）。语句形状用 {@link RecordingDatabase} 断言，
 * 方言行为归集成测试。
 */
class JooqContentRepositoryPollOptionRewriteTest {

    /** pollOptionsOf 投影的三个字段（与仓储 POLL_OPTION_ID/INDEX/LABEL 同名同序）。 */
    private static final Field<?>[] OPTION_ROW = {
            DSL.field(DSL.name("content_poll_option", "id"), byte[].class),
            DSL.field(DSL.name("content_poll_option", "option_index"), Integer.class),
            DSL.field(DSL.name("content_poll_option", "label"), String.class),
    };

    private final ContentRows.World world = new ContentRows.World();
    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqContentRepository repository = new JooqContentRepository(db.dsl(), world.cipher);

    /** 已发布投票帖：2 选项、无话题无媒体，其余事实最小化（对照 ContentRows.repost 的形状）。 */
    private static ContentRecord pollRecord(ContentRows.World world, long lockVersion, List<String> options) {
        ContentVisibilitySnapshot visibility = new ContentVisibilitySnapshot(world.contentId, TENANT,
                world.authorId, VerificationStatus.VERIFIED, TENANT, false, world.pseudonymId,
                ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY, 5L);
        return new ContentRecord(world.contentId, TENANT, world.authorId, ContentType.POLL, world.boardId,
                TITLE, Set.of(), List.of(), BODY, null, null, null, visibility,
                ContentStatus.PUBLISHED, null, 1L, false, false, T0, T1, T1, null, null, null,
                lockVersion, null, null, options, null, null, null, null, null, null);
    }

    /** insert 阶段落库的选项 ID：按 label 找对应 insert 语句的首位绑定（主键）。 */
    private byte[] insertedOptionId(String label) {
        return db.executed().stream()
                .filter(e -> e.normalised().startsWith("insert into `content_poll_option`"))
                .filter(e -> List.of(e.bindings()).contains(label))
                .map(e -> (byte[]) e.bindings()[0])
                .findFirst()
                .orElseThrow(() -> new AssertionError("没有找到 label=" + label + " 的选项 insert"));
    }

    private static List<RecordingDatabase.Executed> statementsAfterMainUpdate(List<RecordingDatabase.Executed> all) {
        for (int index = 0; index < all.size(); index += 1) {
            if (all.get(index).normalised().startsWith("update `content`")) {
                return all.subList(index, all.size());
            }
        }
        throw new AssertionError("没有找到主行 update 语句");
    }

    @Test
    @DisplayName("update 且选项未变：一个字都不动——不删不插 content_poll_option")
    void updateWithUnchangedOptionsLeavesPollOptionsUntouched() {
        repository.insert(pollRecord(world, 1L, List.of("统一校园小程序", "期末互评加权")));
        // MockResult 队列按全语句序消费：主行 CAS、两条 join 表 delete 各消费一个"影响 1 行"，
        // 之后才是 update 阶段"读旧行"的 SELECT（未预置的 SELECT 返回空集）。
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(1);
        db.enqueueRows(OPTION_ROW,
                new Object[]{insertedOptionId("统一校园小程序"), 0, "统一校园小程序"},
                new Object[]{insertedOptionId("期末互评加权"), 1, "期末互评加权"});

        repository.update(Content.restore(pollRecord(world, 2L, List.of("统一校园小程序", "期末互评加权"))), 1L);

        List<RecordingDatabase.Executed> updatePhase = statementsAfterMainUpdate(db.executed());
        assertThat(updatePhase)
                .as("置顶这类纯主行更新不得触碰选项表（读旧行的 SELECT 除外）")
                .noneMatch(e -> e.normalised().contains("delete from `content_poll_option`")
                        || e.normalised().startsWith("insert into `content_poll_option`"));
    }

    @Test
    @DisplayName("update 且选项变更：未变 label 保留原 ID，新 label 拿新 ID——已投票不孤儿化")
    void updateWithChangedOptionPreservesSurvivingLabelId() {
        repository.insert(pollRecord(world, 1L, List.of("统一校园小程序", "期末互评加权")));
        byte[] keptId = insertedOptionId("统一校园小程序");
        byte[] replacedId = insertedOptionId("期末互评加权");
        // 队列全语句序：主行 CAS + 两条 join delete 各一个"影响 1 行"，选项行留给读旧行的 SELECT。
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(1);
        db.enqueueRows(OPTION_ROW,
                new Object[]{keptId, 0, "统一校园小程序"},
                new Object[]{replacedId, 1, "期末互评加权"});

        repository.update(Content.restore(pollRecord(world, 2L, List.of("统一校园小程序", "毕业晚会节目征集"))), 1L);

        List<RecordingDatabase.Executed> optionStatements = statementsAfterMainUpdate(db.executed()).stream()
                .filter(e -> e.normalised().contains("content_poll_option"))
                .toList();
        long deletes = optionStatements.stream()
                .filter(e -> e.normalised().startsWith("delete from `content_poll_option`")).count();
        List<RecordingDatabase.Executed> inserts = optionStatements.stream()
                .filter(e -> e.normalised().startsWith("insert into `content_poll_option`")).toList();
        assertThat(deletes).as("变更时先清空再插").isEqualTo(1);
        assertThat(inserts).hasSize(2);
        // 未变的 label 保留原 ID（byte[] 按内容比，用 Arrays.equals 语义）；
        // 新 label 的 ID 是新值——既不等于被替换的旧 ID，也不等于保留的 ID。
        assertThat(inserts.get(0).bindings()[0]).as("未变选项的 ID 原样保留").isEqualTo(keptId);
        assertThat(inserts.get(0).bindings()[4]).isEqualTo("统一校园小程序");
        assertThat(inserts.get(1).bindings()[0])
                .as("新选项拿新 ID")
                .isNotEqualTo(replacedId)
                .isNotEqualTo(keptId);
        assertThat(inserts.get(1).bindings()[4]).isEqualTo("毕业晚会节目征集");
    }

    @Test
    @DisplayName("insert 路径保持原形状：选项先删后插、全新 UUIDv7")
    void insertStillDeletesThenInsertsFreshOptions() {
        repository.insert(pollRecord(world, 1L, List.of("甲", "乙")));

        List<RecordingDatabase.Executed> all = db.executed();
        assertThat(all.stream().filter(e -> e.normalised().startsWith("delete from `content_poll_option`")).count())
                .isEqualTo(1);
        List<RecordingDatabase.Executed> inserts = all.stream()
                .filter(e -> e.normalised().startsWith("insert into `content_poll_option`")).toList();
        assertThat(inserts).hasSize(2);
        byte[] firstId = (byte[]) inserts.get(0).bindings()[0];
        byte[] secondId = (byte[]) inserts.get(1).bindings()[0];
        assertThat(UuidBytes.toString(firstId)).isNotEqualTo(UuidBytes.toString(secondId));
    }

    @Test
    @DisplayName("计划器：label 是选项身份——重排位置仍保留原 ID")
    void plannerKeepsIdAcrossReorder() {
        PublicId idA = PublicId.random();
        PublicId idB = PublicId.random();
        List<PollOptionRow> existing = List.of(
                new PollOptionRow(idA, 0, "甲"),
                new PollOptionRow(idB, 1, "乙"));

        List<JooqContentRepository.PlannedPollOption> plan =
                JooqContentRepository.planPollOptionRewrite(existing, List.of("乙", "甲"));

        assertThat(plan).hasSize(2);
        assertThat(plan.get(0).optionId()).as("乙 挪到 0 号位仍保留原 ID").isEqualTo(idB);
        assertThat(plan.get(0).optionIndex()).isZero();
        assertThat(plan.get(1).optionId()).as("甲 挪到 1 号位仍保留原 ID").isEqualTo(idA);
        assertThat(plan.get(1).optionIndex()).isEqualTo(1);
    }
}
