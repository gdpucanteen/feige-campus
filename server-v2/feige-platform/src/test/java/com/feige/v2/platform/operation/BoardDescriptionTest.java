package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.BoardRepository;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * V156 验收：板块描述从"契约有、表没有"变成真实可存字段。
 *
 * <p>钉住三条边界：真落库并回显、空白归一为 null、超过 200 字是 400 而不是 INSERT 期 500。
 */
@DisplayName("板块描述：V156 真实列与边界")
class BoardDescriptionTest {

    private static final Instant T0 = Instant.parse("2026-11-08T00:00:00Z");
    private static final long SCHOOL = V2PlatformTestFakes.SCHOOL_A;

    private FakeBoards boards;
    private BoardApplicationService service;
    private ActiveTenant admin;

    @BeforeEach
    void setUp() {
        boards = new FakeBoards();
        service = new BoardApplicationService(boards, new V2PlatformTestFakes.FakeAudit(),
                TimeProvider.fixed(T0));
        admin = new ActiveTenant(V2PlatformTestFakes.id(), SCHOOL, SCHOOL, ActorRole.SCHOOL_ADMIN, 1L,
                java.util.Set.of());
    }

    @Test
    @DisplayName("描述落库并回显；前后空白被裁掉")
    void descriptionIsStoredAndReturned() {
        Board created = service.create(admin, command("  校内闲置交易区  "));

        assertThat(created.description()).isEqualTo("校内闲置交易区");
        assertThat(boards.rows.get(created.id()).description()).isEqualTo("校内闲置交易区");
    }

    @Test
    @DisplayName("空白描述归一为 null，而不是空字符串")
    void blankDescriptionBecomesNull() {
        Board created = service.create(admin, command("   "));

        assertThat(created.description()).isNull();
        assertThat(boards.rows.get(created.id()).description()).isNull();
    }

    @Test
    @DisplayName("描述超过 200 字是 400 VALIDATION_FAILED，且不落库")
    void tooLongDescriptionIsValidationFailed() {
        String tooLong = "描".repeat(Board.MAX_DESCRIPTION_CHARS + 1);

        assertThatThrownBy(() -> service.create(admin, command(tooLong)))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED))
                .hasMessageContaining("板块描述超长");
        assertThat(boards.rows).isEmpty();
    }

    @Test
    @DisplayName("V157 编辑：名称/描述/认证/排序/上下线五格真改，版本 +1 并落 BOARD_UPDATE")
    void updateChangesAllEditableFields() {
        Board created = service.create(admin, command("旧描述"));

        Board updated = service.update(admin, created.id(),
                new BoardApplicationService.UpdateBoard("新名字", "新描述", true, 99, "INACTIVE"));

        assertThat(updated.name()).isEqualTo("新名字");
        assertThat(updated.description()).isEqualTo("新描述");
        assertThat(updated.verifiedOnly()).isTrue();
        assertThat(updated.sortOrder()).isEqualTo(99);
        assertThat(updated.active()).isFalse();
        assertThat(updated.version()).isEqualTo(2L);
        assertThat(boards.rows.get(created.id()).version()).isEqualTo(2L);
    }

    @Test
    @DisplayName("V157 编辑：非法 state 是 400，不是静默当成上线")
    void invalidStateIsRejected() {
        Board created = service.create(admin, command("旧描述"));

        assertThatThrownBy(() -> service.update(admin, created.id(),
                new BoardApplicationService.UpdateBoard("名字", null, false, 0, "ARCHIVED")))
                .isInstanceOf(V2Exception.class)
                .satisfies(ex -> assertThat(((V2Exception) ex).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED))
                .hasMessageContaining("ACTIVE / INACTIVE");
    }

    private static BoardApplicationService.CreateBoard command(String description) {
        return new BoardApplicationService.CreateBoard("闲置交易", "flea-market", description, false, 10);
    }

    private static final class FakeBoards implements BoardRepository {

        private final Map<PublicId, Board> rows = new HashMap<>();

        @Override
        public boolean insert(Board board) {
            rows.put(board.id(), board);
            return true;
        }

        @Override
        public boolean update(Board board, long expectedVersion) {
            Board current = rows.get(board.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            rows.put(board.id(), board.withVersion(expectedVersion + 1));
            return true;
        }

        @Override
        public Optional<Board> findById(PublicId id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public Optional<Board> findByCode(long tenantId, String code) {
            return rows.values().stream().filter(b -> b.tenantId() == tenantId && b.code().equals(code)).findFirst();
        }

        @Override
        public CursorPage<Board> listActive(long tenantId, PublicId cursor, int limit) {
            return new CursorPage<>(java.util.List.of(), null, false);
        }
    }
}
