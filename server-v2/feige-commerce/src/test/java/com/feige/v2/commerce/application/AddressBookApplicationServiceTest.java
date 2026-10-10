package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.time.Instant;

import com.feige.v2.commerce.domain.address.AddressBookEntry;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 地址簿用例（V70 批次）：账号私有（跨账号/跨租户一律不存在）、首条自动默认、上限 50、
 * 电话"留空 = 保留"、置顶清场、软删幂等、lastUsedAt 触达不改版本。
 * 事实由 {@code CommerceFakes.AddressBookEntries} 持有，与 jOOQ 适配器同语义。
 */
class AddressBookApplicationServiceTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-19T08:00:00Z");

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.AddressBookEntries addresses = new CommerceFakes.AddressBookEntries();
    private final AddressBookApplicationService service = new AddressBookApplicationService(addresses, time,
            UnitOfWork.passthrough());

    private final PublicId owner = PublicId.random();
    private final PublicId stranger = PublicId.random();

    private ActiveTenant actorOf(PublicId account) {
        return new ActiveTenant(account, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
    }

    @BeforeEach
    void setUp() {
        addresses.put(AddressBookEntry.newEntry(PublicId.random(), TENANT, stranger, "别人的地址", null, null,
                null, true, T0));
    }

    @Test
    @DisplayName("新增：首条自动成为默认；显式 isDefault=true 清场其余条目")
    void createMakesFirstEntryDefaultAndHonorsExplicitDefault() {
        AddressBookEntry first = service.create(actorOf(owner),
                new AddressBookApplicationService.Upsert("一号宿舍楼菜鸟驿站", null, null, null, null));
        assertThat(first.isDefault()).as("首条地址自动置顶").isTrue();

        AddressBookEntry second = service.create(actorOf(owner),
                new AddressBookApplicationService.Upsert("海伦堡·青云台8栋", "2单元1302", "何同学", "18320099196",
                        null));
        assertThat(second.isDefault()).as("未显式指定不抢默认").isFalse();

        AddressBookEntry pinned = service.create(actorOf(owner),
                new AddressBookApplicationService.Upsert("图书馆", null, null, null, true));
        assertThat(pinned.isDefault()).isTrue();
        assertThat(addresses.findActive(TENANT, owner, first.id())).as("旧默认被清场")
                .get().extracting(AddressBookEntry::isDefault).isEqualTo(false);
        assertThat(service.list(actorOf(owner))).as("默认排最前").first().isEqualTo(pinned);
    }

    @Test
    @DisplayName("跨账号同租户一律不存在（404），不泄露存在性；列表只出本人条目")
    void entriesAreAccountPrivate() {
        assertThat(catchThrowable(() -> service.update(actorOf(owner), PublicId.random(),
                new AddressBookApplicationService.Upsert("x", null, null, null, null))))
                .isInstanceOfSatisfying(V2Exception.class, ex -> assertThat(ex.errorCode())
                        .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThat(service.list(actorOf(owner))).as("别人的条目不进我的列表").isEmpty();
    }

    @Test
    @DisplayName("编辑：电话留空保留原号、显式新号替换；过期版本不得覆盖")
    void updateKeepsPhoneWhenBlankAndRejectsStaleVersion() {
        AddressBookEntry entry = service.create(actorOf(owner),
                new AddressBookApplicationService.Upsert("宿舍楼下", null, "何同学", "18320099196", null));

        AddressBookEntry kept = service.update(actorOf(owner), entry.id(),
                new AddressBookApplicationService.Upsert("宿舍楼下", "5栋", "何同学", "", null));
        assertThat(kept.phone()).as("留空 = 保留原号").isEqualTo("18320099196");

        AddressBookEntry replaced = service.update(actorOf(owner), entry.id(),
                new AddressBookApplicationService.Upsert("宿舍楼下", "5栋", "何同学", "16612345678", null));
        assertThat(replaced.phone()).isEqualTo("16612345678");

        boolean stale = addresses.update(replaced.withDetails("暗中改掉", null, null, null, false,
                replaced.version() - 1, time.now()), replaced.version() - 1);
        assertThat(stale).as("过期版本不得覆盖").isFalse();
    }

    @Test
    @DisplayName("电话格式：非 5~20 位数字 400；地点名称必填")
    void phoneAndPointValidation() {
        Throwable badPhone = catchThrowable(() -> service.create(actorOf(owner),
                new AddressBookApplicationService.Upsert("地点", null, null, "12ab", null)));
        assertThat(badPhone).isInstanceOfSatisfying(V2Exception.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));

        Throwable blankPoint = catchThrowable(() -> service.create(actorOf(owner),
                new AddressBookApplicationService.Upsert("   ", null, null, null, null)));
        assertThat(blankPoint).isInstanceOfSatisfying(V2Exception.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    @DisplayName("上限 50 条：超出 QUOTA_EXCEEDED；软删释放额度且新条目接管默认位")
    void createIsCappedAtFiftyEntries() {
        for (int i = 0; i < AddressBookApplicationService.MAX_ENTRIES; i++) {
            service.create(actorOf(owner),
                    new AddressBookApplicationService.Upsert("地址" + i, null, null, null, null));
        }
        Throwable over = catchThrowable(() -> service.create(actorOf(owner),
                new AddressBookApplicationService.Upsert("第 51 条", null, null, null, null)));
        assertThat(over).isInstanceOfSatisfying(V2Exception.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.QUOTA_EXCEEDED));

        AddressBookEntry last = service.list(actorOf(owner)).get(0);
        service.delete(actorOf(owner), last.id());
        assertThat(addresses.findActive(TENANT, owner, last.id())).isEmpty();
        // 被删的是默认地址：排序最前的存活条目（最新创建）在删除时接管默认位
        var remaining = service.list(actorOf(owner));
        assertThat(remaining.get(0).isDefault()).as("存活条目接管默认位").isTrue();

        // 额度已释放：可再建一条；簿内已有默认，新条目不抢默认
        AddressBookEntry recreated = service.create(actorOf(owner),
                new AddressBookApplicationService.Upsert("删后再建", null, null, null, null));
        assertThat(recreated.isDefault()).as("已有默认时新条目不抢默认").isFalse();
        assertThat(service.list(actorOf(owner)))
                .hasSize(AddressBookApplicationService.MAX_ENTRIES);
    }

    @Test
    @DisplayName("删除幂等；置顶幂等不涨版本；use 只动 lastUsedAt 且让常用地址浮前")
    void deletePinAndUseSemantics() {
        AddressBookEntry seeded = service.create(actorOf(owner),
                new AddressBookApplicationService.Upsert("宿舍楼下", null, null, null, null));
        service.delete(actorOf(owner), seeded.id());
        service.delete(actorOf(owner), seeded.id());
        assertThat(addresses.findActive(TENANT, owner, seeded.id())).as("软删后不可再见").isEmpty();

        AddressBookEntry first = service.create(actorOf(owner),
                new AddressBookApplicationService.Upsert("A 点", null, null, null, null));
        AddressBookEntry second = service.create(actorOf(owner),
                new AddressBookApplicationService.Upsert("B 点", null, null, null, null));
        AddressBookEntry pinned = service.pin(actorOf(owner), second.id());
        assertThat(pinned.isDefault()).isTrue();
        assertThat(service.pin(actorOf(owner), second.id()).version())
                .as("重复置顶幂等，不再涨版本").isEqualTo(pinned.version());
        // first 原是默认（首条自动置顶），second 置顶后 first 必须被清场
        assertThat(addresses.findActive(TENANT, owner, first.id()))
                .get().extracting(AddressBookEntry::isDefault).isEqualTo(false);

        time.advance(Duration.ofMinutes(5));
        AddressBookEntry used = service.use(actorOf(owner), first.id());
        assertThat(used.lastUsedAt()).as("use 返回触达前快照").isNull();
        assertThat(addresses.findActive(TENANT, owner, first.id()))
                .get().extracting(AddressBookEntry::lastUsedAt).isEqualTo(T0.plusSeconds(300));
        assertThat(addresses.findActive(TENANT, owner, first.id()))
                .get().extracting(AddressBookEntry::version).as("use 不产生新版本").isEqualTo(first.version());

        assertThat(service.list(actorOf(owner))).first().isEqualTo(pinned);
        assertThat(service.list(actorOf(owner))).element(1)
                .as("最近使用的排到非默认最前").isEqualTo(
                        addresses.findActive(TENANT, owner, first.id()).orElseThrow());
    }
}
