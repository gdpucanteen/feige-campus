package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.domain.address.AddressBookEntry;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.AddressBookRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.text.PhoneMask;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 地址簿用例（契约 {@code listAddresses} / {@code createAddress} / {@code updateAddress} /
 * {@code deleteAddress} / {@code pinAddress} / {@code useAddress}，V70 批次）。
 *
 * <p>地址簿是跑腿取送与二手自取共用的用户资产：发单/下单时从地址簿选择，
 * 订单侧保存的是<b>文本快照</b>（与美团跑腿同口径）——条目后续改名/删除不影响历史订单，
 * 因此本服务与订单域零耦合。
 *
 * <p>不可让的口径：
 * <ol>
 *   <li><b>租户与账号只取令牌</b>：请求体里不存在账号位，跨账号同租户也按 404 答（不泄露存在性）；</li>
 *   <li><b>每账号上限 {@value #MAX_ENTRIES} 条</b>：地址簿一次拉全（列表无游标），上限同时是
 *       滥用闸（{@code QUOTA_EXCEEDED}）；首条地址自动成为默认，用户不用理解"默认地址"概念也能用；</li>
 *   <li><b>电话只进密文、只出脱敏</b>：入参校验 5~20 位数字后交适配器加密（AAD 绑行），
 *       读路径由交付层用 {@link PhoneMask} 脱敏，明文永不出服务端内存；</li>
 *   <li><b>并发编辑后到者败</b>：CAS 落败转 {@code CONFLICT}（"地址已被修改，请刷新"），
 *       不做静默覆盖；置顶的清场写与置顶写之间的微小竞窗最多产生同账号双默认，
 *       列表排序使两者都排最前，下一次置顶自愈（不为此引入唯一索引的生成列技巧）。</li>
 * </ol>
 */
public class AddressBookApplicationService {

    /** 每账号在册条目上限；列表端点按"一次拉全"建模的前提就是本上限存在。 */
    public static final int MAX_ENTRIES = 50;

    private final AddressBookRepository addresses;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = java.util.Objects.requireNonNull(metrics, "metrics");
    }

    public AddressBookApplicationService(AddressBookRepository addresses, TimeProvider time, UnitOfWork unitOfWork) {
        this.addresses = Objects.requireNonNull(addresses, "addresses");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /** 契约 {@code AddressBookUpsertRequest}（create 与 update 共用形状）。 */
    public record Upsert(String pointName, String doorDetail, String contactName, String phone, Boolean isDefault) {
    }

    /** 我的地址簿（默认在前、最近使用在前）。 */
    public List<AddressBookEntry> list(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        return addresses.listActive(actor.tenantId(), actor.actorId());
    }

    /**
     * 新增地址：首条自动置顶；{@code isDefault=true} 时清场其余条目的默认位。
     * 上限 50 条，超出 {@code QUOTA_EXCEEDED}——删掉不用的地址再试。
     */
    public AddressBookEntry create(ActiveTenant actor, Upsert command) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> {
            long existing = addresses.countActive(actor.tenantId(), actor.actorId());
            if (existing >= MAX_ENTRIES) {
                metrics.quotaExceeded("address_book");
            }
            Invariant.check(existing < MAX_ENTRIES, ErrorCode.QUOTA_EXCEEDED,
                    "地址簿最多保存 " + MAX_ENTRIES + " 条地址，请先删除不用的地址");
            boolean makeDefault = Boolean.TRUE.equals(command.isDefault()) || existing == 0;
            Instant now = time.now();
            AddressBookEntry entry = AddressBookEntry.newEntry(PublicId.random(), actor.tenantId(), actor.actorId(),
                    normalizePoint(command.pointName()), normalizeText(command.doorDetail(), 120, "门牌详情"),
                    normalizeText(command.contactName(), 32, "联系人"),
                    normalizePhone(command.phone()), makeDefault, now);
            if (makeDefault) {
                addresses.clearDefaultsExcept(actor.tenantId(), actor.actorId(), entry.id(), now);
            }
            addresses.insert(entry);
            return entry;
        });
    }

    /**
     * 编辑地址：电话留空 = 保留原号码（响应里只有脱敏形态，客户端没有明文可回填，
     * "空即不变"是唯一不逼用户重输的语义）；显式传新号码才替换。
     */
    public AddressBookEntry update(ActiveTenant actor, PublicId id, Upsert command) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(command, "command");
        return unitOfWork.inTransaction(() -> {
            AddressBookEntry existing = findActiveOrNotFound(actor, id);
            boolean makeDefault = Boolean.TRUE.equals(command.isDefault());
            String phone = command.phone() == null || command.phone().isBlank()
                    ? existing.phone()
                    : normalizePhone(command.phone());
            Instant now = time.now();
            AddressBookEntry updated = existing.withDetails(normalizePoint(command.pointName()),
                    normalizeText(command.doorDetail(), 120, "门牌详情"),
                    normalizeText(command.contactName(), 32, "联系人"), phone, makeDefault,
                    existing.version(), now);
            if (makeDefault && !existing.isDefault()) {
                addresses.clearDefaultsExcept(actor.tenantId(), actor.actorId(), id, now);
            }
            if (!addresses.update(updated, existing.version())) {
                throw ErrorCode.CONFLICT.of("地址已被修改，请刷新后重试");
            }
            return updated;
        });
    }

    /**
     * 置顶（设为默认地址）。重复置顶幂等返回当前事实，不重复清场。
     */
    public AddressBookEntry pin(ActiveTenant actor, PublicId id) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(id, "id");
        return unitOfWork.inTransaction(() -> {
            AddressBookEntry existing = findActiveOrNotFound(actor, id);
            if (existing.isDefault()) {
                return existing;
            }
            Instant now = time.now();
            addresses.clearDefaultsExcept(actor.tenantId(), actor.actorId(), id, now);
            AddressBookEntry pinned = existing.pinned(existing.version(), now);
            if (!addresses.update(pinned, existing.version())) {
                throw ErrorCode.CONFLICT.of("地址已被修改，请刷新后重试");
            }
            return pinned;
        });
    }

    /**
     * 标记"已使用"：选择器选中即触达，让最常用的地址自然浮到列表前部。
     * 只推进 {@code lastUsedAt}，是展示排序事实不是编辑，不产生新版本。
     */
    public AddressBookEntry use(ActiveTenant actor, PublicId id) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(id, "id");
        AddressBookEntry existing = findActiveOrNotFound(actor, id);
        addresses.touchUsed(actor.tenantId(), actor.actorId(), id, time.now());
        return existing;
    }

    /**
     * 删除地址（软删）。幂等：目标不存在或已删同样成功——删按钮不该和弱网重放打架。
     * 被删的是默认地址时，排序最前的存活条目自动接管默认位（列表永远有一个"置顶"锚点）。
     */
    public void delete(ActiveTenant actor, PublicId id) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(id, "id");
        unitOfWork.inTransaction(() -> {
            AddressBookEntry existing = addresses.findActive(actor.tenantId(), actor.actorId(), id)
                    .filter(AddressBookEntry::active)
                    .orElse(null);
            addresses.softDelete(actor.tenantId(), actor.actorId(), id, time.now());
            if (existing != null && existing.isDefault()) {
                addresses.promoteFirstToDefault(actor.tenantId(), actor.actorId(), time.now());
            }
            return null;
        });
    }

    // ------------------------------------------------------------------ 内部

    private AddressBookEntry findActiveOrNotFound(ActiveTenant actor, PublicId id) {
        return addresses.findActive(actor.tenantId(), actor.actorId(), id)
                .filter(AddressBookEntry::active)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("地址不存在或已删除"));
    }

    private static String normalizePoint(String raw) {
        String value = raw == null ? "" : raw.trim();
        Invariant.check(!value.isEmpty(), ErrorCode.VALIDATION_FAILED, "请填写地点名称");
        Invariant.check(value.length() <= 120, ErrorCode.VALIDATION_FAILED, "地点名称最多 120 字");
        return value;
    }

    private static String normalizeText(String raw, int maxLength, String field) {
        String value = raw == null ? null : raw.trim();
        if (value == null || value.isEmpty()) {
            return null;
        }
        Invariant.check(value.length() <= maxLength, ErrorCode.VALIDATION_FAILED, field + "最多 " + maxLength + " 字");
        return value;
    }

    /** 联系电话：5~20 位数字（校内短号与长途都能存）；格式不对按 400 答，不静默丢弃。 */
    private static String normalizePhone(String raw) {
        String value = raw == null ? null : raw.trim();
        if (value == null || value.isEmpty()) {
            return null;
        }
        Invariant.check(value.matches("[0-9]{5,20}"), ErrorCode.VALIDATION_FAILED,
                "联系电话须为 5~20 位数字");
        return value;
    }
}
