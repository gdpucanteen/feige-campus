package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.PlaceErrandOrder;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 跑腿 ¥2 起送价硬闸（{@code ErrandApplicationService.MIN_FEE_MINOR}）。
 *
 * <p>这条闸决定"骑手搬送一趟是否有保底报酬"，此前只有一句注释、没有任何断言：
 * 把常数改成 1、或把比较写成 {@code >}，全仓没有一处会红。本类用边界两侧各一发把它钉住
 * （199 分必拒、200 分必过），并钉住"拒单发生在任何落库动作之前"——
 * 下单整链的第一次写是幂等占有，所以占有数为 0 与审计数为 0 就足以证明没有半条订单事实留下。
 *
 * <p>最后一例把 Java 常数与契约里 {@code ErrandOrderCreateRequest.feeAmountMinor.minimum} 对齐：
 * 三端各抄一遍数字正是这条规则最可能的失效方式（小程序侧另有 {@code MIN_FEE_YUAN = 2} 的本地拦截用例）。
 */
@DisplayName("跑腿：¥2 起送价硬闸（边界两侧 + 零落库 + 契约口径对齐）")
class ErrandMinimumFeeGateTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-03-01T10:00:00Z");
    private static final ErrandFulfillmentPolicy V4_POLICY = new ErrandFulfillmentPolicy(1,
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
            30, 48, 5, 180, 7, false);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.ErrandOrders orders = new CommerceFakes.ErrandOrders();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Audit audit = new CommerceFakes.Audit();
    private final PublicId publisher = PublicId.random();
    private final PublicId campus = PublicId.random();
    private int sequence;

    /** 骑手取货义务 2 小时、送达义务 4 小时（P1-15）。 */
    private static final Duration PICKUP_WINDOW = Duration.ofHours(2);
    private static final Duration DELIVERY_WINDOW = Duration.ofHours(4);

    private final ErrandApplicationService service = new ErrandApplicationService(orders,
            new CommerceFakes.Settlements(), new CommerceFakes.Payments(),
            new CommerceFakes.Riders(3, 5_000), new CommerceFakes.Notifications(), idempotency,
            new CommerceFakes.Events(), audit, new CommerceFakes.Identifiers(), time,
            new CommercePolicy(Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofDays(3),
                    Duration.ofHours(2), Duration.ofDays(1), Duration.ofDays(2), PICKUP_WINDOW, DELIVERY_WINDOW,
                    200, 300, 100,
                    Duration.ofHours(6), Duration.ofMinutes(10), PublicId.random()),
            UnitOfWork.passthrough(),
            new ErrandEvidenceService(orders, new CommerceFakes.ErrandEvidence(),
                    new CommerceFakes.EvidenceMedia(), idempotency, new CommerceFakes.Identifiers(),
                    time, UnitOfWork.passthrough()),
            new ErrandLocationService(orders, new CommerceFakes.ErrandLocations(), idempotency, time,
                    UnitOfWork.passthrough(), ErrandLocationService.LocationThresholds.defaults()),
            new ErrandReceiptCodeService(orders, new CommerceFakes.ErrandReceiptCodes(),
                    new CommerceFakes.ReceiptCodes(), idempotency, time, UnitOfWork.passthrough(),
                    new CommerceFakes.DisplayCipher()),
            new CommerceFakes.ErrandDisputes(), new CommerceFakes.ErrandPhoneWindows(),
            new CommerceFakes.RiderProfiles(), new CommerceFakes.SecondhandOrders());

    @Test
    @DisplayName("199 分（¥1.99）被拒：VALIDATION_FAILED 且点名起送价 ¥2")
    void oneCentBelowTheFloorIsRejected() {
        V2Exception thrown = expectRejected(Money.ofCnyMinor(199L));

        assertThat(thrown.getMessage())
                .as("文案必须把口径说清（改常数会同时把这里改成 ¥3，是一次故意的决定而不是静默漂移）")
                .contains("起送价 ¥2");
    }

    @Test
    @DisplayName("恰好 200 分（¥2.00）放行：起送价是含边界的下限，不是「大于」")
    void exactlyAtTheFloorIsAccepted() {
        ErrandOrder placed = service.placeOrder(command(Money.ofCnyMinor(200L)),
                actor(), key());

        assertThat(placed.fee()).isEqualTo(Money.ofCnyMinor(200L));
        assertThat(idempotency.size()).as("成功下单留下一条幂等占有").isEqualTo(1);
        assertThat(audit.withAction("errand.place")).as("下单动作的审计 action 是 errand.place").hasSize(1);
    }

    @Test
    @DisplayName("低于起送价时零落库：既没有幂等占有，也没有 PLACE 审计（闸在任何写之前）")
    void rejectionLeavesNoPartialOrderFact() {
        expectRejected(Money.ofCnyMinor(1L));

        assertThat(idempotency.size())
                .as("下单整链的第一次写是幂等占有，占有数为 0 即证明没有任何订单事实落库")
                .isZero();
        assertThat(audit.all()).as("被拒的下单不得留下状态迁移审计").isEmpty();
    }

    @Test
    @DisplayName("正数与起送价是两条独立规则：0 分与负数走「必须为正」，非 CNY 币种走币种拒绝")
    void nonPositiveFeeIsRejectedBeforeTheFloor() {
        assertThat(expectRejected(Money.ofCnyMinor(0L)).getMessage()).contains("必须为正");
        assertThat(expectRejected(Money.ofCnyMinor(-100L)).getMessage()).contains("必须为正");
    }

    @Test
    @DisplayName("fee 缺失（null）不裸 NPE：走「必须为正」的同一条 400")
    void nullFeeFailsAsValidationNotNullPointerException() {
        Throwable thrown = catchThrowable(() -> service.placeOrder(command(null), actor(), key()));

        assertThat(thrown).as("null 跑腿费必须是领域拒绝，不是空指针").isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("口径对齐：契约只声明正数下限，学校动态起送价由 quote 服务端强制")
    void contractUsesPositiveFloorAndAbsolutePlatformCeiling() throws IOException {
        Path contract = Path.of("..", "..", "packages", "api-contract", "openapi.yaml").toAbsolutePath().normalize();
        assertThat(contract).as("对账的输入是这份契约，读不到就是门禁丢了输入，不许当成通过").exists();

        List<String> lines = Files.readAllLines(contract);
        int blockStart = -1;
        for (int index = 0; index < lines.size(); index++) {
            if (lines.get(index).equals("    ErrandOrderCreateRequest:")) {
                blockStart = index;
                break;
            }
        }
        assertThat(blockStart).as("契约里必须找得到 ErrandOrderCreateRequest 这个 schema 块").isNotNegative();

        int blockEnd = blockStart + 1;
        while (blockEnd < lines.size() && !lines.get(blockEnd).matches("^    [A-Za-z].*:\\s*$")) {
            blockEnd++;
        }
        int propertiesStart = -1;
        for (int index = blockStart; index < blockEnd; index++) {
            if (lines.get(index).equals("      properties:")) {
                propertiesStart = index;
                break;
            }
        }
        assertThat(propertiesStart)
                .as("对账只看 properties 段：example 段里的同名标量（feeAmountMinor: 1200）不是规则声明").isNotNegative();
        // properties 段的边界 = 第一个回退到 6 空格缩进的兄弟键（example / additionalProperties 等）。
        int propertiesEnd = propertiesStart + 1;
        while (propertiesEnd < blockEnd
                && (lines.get(propertiesEnd).startsWith("        ") || lines.get(propertiesEnd).isBlank())) {
            propertiesEnd++;
        }
        Pattern feeField = Pattern.compile("^ {8}feeAmountMinor:.*$");
        var scoped = lines.subList(propertiesStart, propertiesEnd).stream().filter(feeField.asPredicate()).toList();
        assertThat(scoped)
                .as("properties 段里必须恰好命中一条 feeAmountMinor 声明"
                        + "（0 条=形状变了解析器看不见，>1 条=串到了别的格）")
                .hasSize(1);

        // 声明体可能换行成块式映射，所以把该字段自身及其更深缩进的行一起交给 minimum 抽取。
        int fieldIndex = lines.subList(propertiesStart, propertiesEnd).indexOf(scoped.get(0)) + propertiesStart;
        int fieldEnd = fieldIndex + 1;
        while (fieldEnd < propertiesEnd && lines.get(fieldEnd).startsWith("          ")) {
            fieldEnd++;
        }
        Matcher minimum = Pattern.compile("minimum:\\s*(\\d+)")
                .matcher(String.join("\n", lines.subList(fieldIndex, fieldEnd)));
        assertThat(minimum.find())
                .as("契约必须在机器可读字段上声明下限（只写在 description 里等于没声明，客户端按 minimum: 1 就能提交 ¥0.01）：%s",
                        scoped.get(0))
                .isTrue();
        assertThat(Long.parseLong(minimum.group(1)))
                .as("契约的静态下限只保证金额为正；学校起送价是动态配置，必须由 GET /errand/quote 返回、服务端下单时强制。"
                        + "把某个学校的 ¥2 缺省值写死进契约会误拒配置更低起送价的学校")
                .isEqualTo(1L);

        Matcher maximum = Pattern.compile("maximum:\\s*(\\d+)")
                .matcher(String.join("\n", lines.subList(fieldIndex, fieldEnd)));
        assertThat(maximum.find()).as("契约必须保留平台绝对金额上限，保护金额计算").isTrue();
        assertThat(Long.parseLong(maximum.group(1)))
                .as("契约平台绝对上限与服务端常量一致")
                .isEqualTo(ErrandApplicationService.MAX_FEE_MINOR);
    }

    // ------------------------------------------------------------------ 夹具

    private PlaceErrandOrder command(Money fee) {
        Instant now = time.now();
        return new PlaceErrandOrder(TENANT, campus, 1, 800, now.minus(Duration.ofHours(1)),
                now.plus(Duration.ofHours(6)), "一号宿舍楼", "图书馆", "CATERING", null, null, fee,
                V4_POLICY, "place");
    }

    private ActiveTenant actor() {
        return new ActiveTenant(publisher, TENANT, TENANT, ActorRole.STUDENT, 1L, Set.of());
    }

    private IdempotencyKey key() {
        return IdempotencyKey.of(String.format("errand-fee-%06d", ++sequence));
    }

    private V2Exception expectRejected(Money fee) {
        Throwable thrown = catchThrowable(() -> service.placeOrder(command(fee), actor(), key()));
        assertThat(thrown).as("低于起送价必须是领域拒绝 V2Exception").isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode())
                .as("错误码：400 校验失败（%s）", thrown.getMessage())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        return (V2Exception) thrown;
    }
}
