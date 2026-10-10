package com.feige.v2.web.rest.commerce;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.AddressBookApplicationService;
import com.feige.v2.commerce.application.AddressBookApplicationService.Upsert;
import com.feige.v2.commerce.domain.address.AddressBookEntry;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.text.PhoneMask;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 地址簿的交付面（V70）：跑腿取送与二手自取共用的收发件地址选择器事实。
 *
 * <p>交付层只做四件事：取服务端签发的租户与身份、把契约字段绑成命令、调用应用服务、
 * 聚合翻成契约视图。上限/默认位/软删/电话加解密全部在应用服务与适配器里；
 * 本层额外守一条红线——<b>响应里的电话只允许是 {@link PhoneMask} 的产出</b>，
 * 领域对象里的明文中转值绝不出门。
 *
 * <p>列表按"一次拉全"建模（应用服务有 50 条硬上限），无游标；
 * 地址是账号私有资产，不存在跨账号可见性口径。
 */
@RestController
@RequestMapping("/api/v2/addresses")
public class V2AddressBookController {

    private final AddressBookApplicationService addresses;

    public V2AddressBookController(AddressBookApplicationService addresses) {
        this.addresses = Objects.requireNonNull(addresses, "addresses");
    }

    // ------------------------------------------------------------------ 查询

    /** 我的地址簿（契约 {@code listAddresses}）：默认在前、最近使用在前。 */
    @GetMapping
    public AddressBookListView listAddresses(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        return new AddressBookListView(addresses.list(actor).stream().map(V2AddressBookController::viewOf).toList());
    }

    // ------------------------------------------------------------------ 写入

    /**
     * 新增地址（契约 {@code createAddress}，201）：幂等键必填；首条自动置顶，
     * 上限 50 条（{@code QUOTA_EXCEEDED}），电话 5~20 位数字（400）。租户与账号取自令牌。
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AddressEntryView createAddress(@RequestBody @Valid AddressBookUpsertRequest body,
                                          HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        return viewOf(addresses.create(actor,
                new Upsert(body.pointName(), body.doorDetail(), body.contactName(), body.phone(),
                        body.isDefault())));
    }

    /**
     * 编辑地址（契约 {@code updateAddress}）：CAS 并发保护，落败 409；
     * 电话留空 = 保留原号码（响应只有脱敏形态，客户端没有明文可回填）。
     */
    @PatchMapping("/{id}")
    public AddressEntryView updateAddress(@PathVariable String id,
                                          @RequestBody @Valid AddressBookUpsertRequest body,
                                          HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        return viewOf(addresses.update(actor, requireId(id),
                new Upsert(body.pointName(), body.doorDetail(), body.contactName(), body.phone(),
                        body.isDefault())));
    }

    /** 删除地址（契约 {@code deleteAddress}，204）：软删且幂等，重复删同样 204；幂等键房规与全部写操作一致。 */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAddress(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        addresses.delete(actor, requireId(id));
    }

    /** 置顶（契约 {@code pinAddress}）：设为默认地址，同账号其余条目的默认位清场。 */
    @PostMapping("/{id}/pin")
    public AddressEntryView pinAddress(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        return viewOf(addresses.pin(actor, requireId(id)));
    }

    /** 标记已使用（契约 {@code useAddress}）：选择器选中即触达，最常用的地址浮到列表前部。 */
    @PostMapping("/{id}/use")
    public AddressEntryView useAddress(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        requireIdempotencyKey(request);
        return viewOf(addresses.use(actor, requireId(id)));
    }

    // ------------------------------------------------------------------ 契约形状（请求）

    /** 契约 {@code AddressBookUpsertRequest}：pointName 必填；电话可空（编辑时空 = 保留原号）。 */
    public record AddressBookUpsertRequest(@NotBlank @Size(max = 120) String pointName,
                                           @Size(max = 120) String doorDetail,
                                           @Size(max = 32) String contactName,
                                           @Size(max = 20) String phone,
                                           Boolean isDefault) {
    }

    // ------------------------------------------------------------------ 契约形状（响应）

    /** 契约 {@code AddressBookListResponse}：地址簿有 50 条上限，一次拉全，无游标。 */
    public record AddressBookListView(List<AddressEntryView> items) {
    }

    /**
     * 契约 {@code AddressBookEntry}。{@code phoneMasked} 是服务端脱敏产出
     * （138****5678），无电话时整个键缺席；明文形态不存在于任何响应。
     */
    public record AddressEntryView(String id, String pointName, String doorDetail, String contactName,
                                   String phoneMasked, boolean isDefault, Instant lastUsedAt,
                                   Instant createdAt, Instant updatedAt) {
    }

    // ------------------------------------------------------------------ 映射

    static AddressEntryView viewOf(AddressBookEntry entry) {
        String masked = PhoneMask.mask(entry.phone());
        return new AddressEntryView(entry.id().value(), entry.pointName(), entry.doorDetail(), entry.contactName(),
                masked, entry.isDefault(), entry.lastUsedAt(), entry.createdAt(), entry.updatedAt());
    }

    // ------------------------------------------------------------------ 私有

    private static void requireIdempotencyKey(HttpServletRequest request) {
        if (V2Requests.idempotencyKey(request) == null) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("地址簿写操作必须携带 Idempotency-Key 头");
        }
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
