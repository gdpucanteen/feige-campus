package com.feige.v2.commerce.config;

import java.time.Duration;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandOrderOpenCaseAdapter;
import com.feige.v2.commerce.application.SecondhandPayoutHoldService;
import com.feige.v2.commerce.application.SecondhandSellerDebtService;
import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.application.SecondhandCreditApplicationService;
import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.SecondhandMembershipApplicationService;
import com.feige.v2.commerce.application.SecondhandPolicyApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.commerce.port.ReservationRepository;
import com.feige.v2.commerce.port.RiderDocumentRepository;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.commerce.port.SecondhandFeeSnapshotRepository;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 交易上下文（二手担保交易 + 跑腿）的组装根。
 *
 * <p>这里刻意不出现任何 Spring 注解：{@code feige-commerce} 的编译期依赖只有 kernel 与 contracts，
 * 一旦在本模块写 {@code @Service/@Bean}，ArchUnit 门禁与 pom 都会立刻失败。
 * 交付层（feige-bootstrap）用 {@code @Bean} 把端口实现递给 {@link #compose} 即可，
 * 构造顺序与共享实例约束留在这里，使"接线"在纯单测里就能被跑起来。
 *
 * <p>关键不变量：
 * <ul>
 *   <li>四个用例入口必须共享同一批仓储与同一份 {@link CommercePolicy}——分开各 compose 一次会得到
 *       两套互不相干的幂等仓储与订单号发生器，超卖与重复放款要等并发时才暴露；</li>
 *   <li>{@code SettlementCommandPort} 与 {@code PaymentQueryPort} 是交易域通向资金域的唯一通道：
 *       前者只投递命令（jOOQ 落 {@code commerce_settlement_command} 队列表），后者只读资金事实复核，
 *       本配置不引入任何 money 类型——命令队列由资金侧消费，两侧解耦；</li>
 *   <li>预约 TTL 必须取自 {@code policy.timeouts().reservationWindow()} 而不是另配一个数：
 *       下单预占与到期释放如果用了两个不同的窗口，会出现"订单还活着、库存已被放掉"的窗口。</li>
 * </ul>
 */
public record CommerceConfiguration(CommercePolicy policy) {

    /**
     * 骑手条款版本的缺省值（部署可用 {@code feige.v2.errand.rider-terms-version} 覆盖）。
     * 换条款 = 换版本号：submit 的 {@code acceptedTermsVersion} 与 eligibility 下发的
     * {@code riderTermsVersion} 都以它为唯一基准。
     */
    public static final String DEFAULT_RIDER_TERMS_VERSION = "rider-terms-2026-09";

    public CommerceConfiguration {
        Objects.requireNonNull(policy, "policy");
    }

    /**
     * 生产默认口径：预约 15 分钟、支付 30 分钟、发货 3 天、骑手接单 2 小时、
     * 取货 2 小时、送达 4 小时、自动确认收货 10 天、仲裁举证 2 天；
     * 卖家佣金 2%、骑手佣金 3%、骑手违约扣 1%（口径提示：二手佣金/骑手抽成的运营真源在二手全局设置
     * FeePolicy 与跑腿配置中心；本行 200/300/100 是测试/无快照回落档，生产结算恒走费率快照）。
     * 结算命令 6 小时内可重投、回执丢失 10 分钟后重试。
     *
     * <p>取货/送达窗口（P1-15）必须显式声明：它们是"骑手接单后不履约"这条链的唯一触发阈值，
     * 缺省成 0 会让全部在途订单在下一轮扫描被立即判违约。
     *
     * @param systemOperatorId 系统执行者（超时任务/回执消费）的稳定身份，由部署配置显式给出
     */
    public static CommerceConfiguration productionDefaults(PublicId systemOperatorId) {
        Objects.requireNonNull(systemOperatorId, "systemOperatorId");
        return new CommerceConfiguration(new CommercePolicy(
                Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofDays(3), Duration.ofHours(2),
                Duration.ofDays(10), Duration.ofDays(2), Duration.ofHours(2), Duration.ofHours(4),
                200, 300, 100, Duration.ofHours(6), Duration.ofMinutes(10), systemOperatorId));
    }

    /**
     * @param unitOfWork 多步写（订单 CAS + 库存预占 + 幂等占有 + 审计）的工作单元；
     *                   生产装配必须给 JooqUnitOfWork，内存测试台给 passthrough。
     */
    public CommerceServices compose(PortBundle ports, UnitOfWork unitOfWork) {
        return compose(ports, unitOfWork, DEFAULT_RIDER_TERMS_VERSION, com.feige.v2.kernel.observability.V2Metrics.noop());
    }

    /**
     * 带骑手条款版本的组装。版本由部署配置给出（bootstrap 装配 {@code feige.v2.errand.rider-terms-version}），
     * 既是 eligibility 下发的 {@code riderTermsVersion}，也是 submit 校验的基准，两处必须同源。
     */
    public CommerceServices compose(PortBundle ports, UnitOfWork unitOfWork, String riderTermsVersion) {
        return compose(ports, unitOfWork, riderTermsVersion, com.feige.v2.kernel.observability.V2Metrics.noop());
    }

    public CommerceServices compose(PortBundle ports, UnitOfWork unitOfWork, String riderTermsVersion,
                                    com.feige.v2.kernel.observability.V2Metrics metrics) {
        Objects.requireNonNull(ports, "ports");
        Objects.requireNonNull(unitOfWork, "unitOfWork");
        ErrandEvidenceService evidenceService = new ErrandEvidenceService(ports.errandOrders(),
                ports.errandEvidence(), ports.errandEvidenceMedia(), ports.idempotency(), ports.identifiers(),
                ports.time(), unitOfWork);
        ErrandLocationService locationService = new ErrandLocationService(ports.errandOrders(),
                ports.errandLocations(), ports.idempotency(), ports.time(), unitOfWork,
                ErrandLocationService.LocationThresholds.defaults());
        ErrandReceiptCodeService receiptCodes = new ErrandReceiptCodeService(ports.errandOrders(),
                ports.errandReceiptCodes(), ports.receiptCodeCodec(), ports.idempotency(), ports.time(),
                unitOfWork, ports.receiptDisplayCipher());
        ErrandApplicationService errands = new ErrandApplicationService(ports.errandOrders(),
                ports.settlements(), ports.payments(), ports.riderEligibility(), ports.notifications(),
                ports.idempotency(), ports.events(), ports.audit(), ports.identifiers(), ports.time(), policy,
                unitOfWork, evidenceService, locationService, receiptCodes, ports.errandDisputes(),
                ports.errandPhoneWindows(), ports.riderProfiles(), ports.secondhandOrders());
        errands.setMetrics(metrics);
        // V171 合票代收：下单时要读来源二手订单冻结的运费，才能判定"这笔钱已经随商品款收妥"。
        // 不注入的后果是这一功能静默关闭（跑腿单永远停在 UNPAID、骑手抢不到单），所以生产装配必须显式给。
        errands.setSecondhandFeeSnapshots(ports.feeSnapshots());
        // 商品与骑手自助是"同一批事实的第二批入口"：商品发布要复用同一套幂等表与发号器，
        // 否则两条入口各自 claim 同一把 Idempotency-Key，重试就会造出两条在架商品/两次建档。
        // 库存行初值也由发布落（ensureStock 幂等），否则预占侧缺行等同售罄，所有下单必失败。
        // 准入/配额策略先于商品服务组装：发布链路在应用服务内做认证与额度判定，
        // 交付层只透传决策——把准入下沉到这里，新增入口就不可能"忘了调"。
        SecondhandPolicyApplicationService policy = new SecondhandPolicyApplicationService(
                ports.secondhandListings(), ports.secondhandSettings(), ports.membershipEntitlements(),
                ports.studentVerifications(), ports.time());
        TradeApplicationService trades = new TradeApplicationService(ports.secondhandOrders(),
                ports.reservations(), ports.settlements(), ports.payments(), ports.notifications(),
                ports.idempotency(), ports.events(), ports.audit(), ports.identifiers(), ports.time(), this.policy,
                unitOfWork, ports.studentVerifications(), ports.secondhandSettings(),
                ports.membershipEntitlements(), ports.feeSnapshots(), ports.secondhandListings());
        // 退款申请结果埋点（与 errands/riders 同一后置注入口径：构造器签名不动，单测零感知）。
        trades.setMetrics(metrics);
        SecondhandListingApplicationService listings = new SecondhandListingApplicationService(
                ports.secondhandListings(), ports.secondhandOrders(), ports.reservations(), ports.idempotency(),
                ports.identifiers(), ports.time(), policy, metrics, unitOfWork);
        SecondhandMembershipApplicationService membership = new SecondhandMembershipApplicationService(
                policy, ports.secondhandSettings(), ports.membershipEntitlements(), ports.idempotency(),
                ports.identifiers(), ports.time(), unitOfWork);
        SecondhandCreditApplicationService credit = new SecondhandCreditApplicationService(ports.creditStore(),
                ports.time());
        // P1-S8：仲裁裁决同事务落败诉扣分；credit 晚于 trades 构造，setter 补线。
        trades.setCreditService(credit);
        // V155：二手全额退款 ⇒ 收口"还没开始跑"的跑腿单（同一笔钱不再驱动两次履约）。
        trades.setErrandInvalidation(errands::invalidateSource);
        // V172 卖家包邮：平台垫付的那一趟，二手结算放款时从卖家净额扣回。
        // compose 内部闭环（两个对象都在这里），不注入的后果是垫付永远收不回来。
        trades.setErrandAdvances(errands);
        // V173 售后冻结：确认收货后货款先冻、到期解冻；天数(0..30)由运营在后台配，代码不写死。
        SecondhandPayoutHoldService payoutHolds = new SecondhandPayoutHoldService(
                ports.payoutHoldSettings(), ports.payoutHolds(),
                new SecondhandOrderOpenCaseAdapter(ports.secondhandOrders()));
        trades.setPayoutHolds(payoutHolds);
        // V177 卖家欠款台账（§12.2 第二层；V179 起不再产生新行）：提现/发布两处闸门、
        // 退款成交即冲销。风险准备金（V177 第三层）已于 V181 整体拆除，这里只剩台账。
        SecondhandSellerDebtService sellerDebts = new SecondhandSellerDebtService(ports.sellerDebts());
        trades.setSellerDebts(sellerDebts);
        listings.setSellerDebts(sellerDebts);
        trades.setErrandPickup(new com.feige.v2.commerce.application.SecondhandErrandPickupAdapter(
                ports.errandOrders()));
        RiderApplicationService riders = new RiderApplicationService(ports.riderProfiles(), ports.riderDocuments(),
                ports.riderEligibility(), ports.errandOrders(), ports.errandEvidenceMedia(), ports.events(),
                ports.identifiers(), ports.time(), riderTermsVersion);
        riders.setMetrics(metrics);
        return new CommerceServices(trades, errands, evidenceService, locationService, receiptCodes,
                listings, riders, policy, membership, credit, payoutHolds, sellerDebts);
    }

    /** 端口清单：由基础设施层（feige-infrastructure/db/commerce）提供实现。 */
    public record PortBundle(SecondhandOrderRepository secondhandOrders,
                             SecondhandListingRepository secondhandListings,
                             ErrandOrderRepository errandOrders,
                             com.feige.v2.commerce.port.ErrandEvidenceRepository errandEvidence,
                             com.feige.v2.commerce.port.ErrandEvidenceMediaPort errandEvidenceMedia,
                             com.feige.v2.commerce.port.ErrandLocationRepository errandLocations,
                             com.feige.v2.commerce.port.ErrandReceiptCodeRepository errandReceiptCodes,
                             com.feige.v2.commerce.port.ReceiptCodeCodec receiptCodeCodec,
                             ErrandReceiptServiceCipher receiptDisplayCipher,
                             com.feige.v2.commerce.port.ErrandDisputeRepository errandDisputes,
                             com.feige.v2.commerce.port.ErrandPhoneWindowRepository errandPhoneWindows,
                             ReservationRepository reservations,
                             SettlementCommandPort settlements,
                             PaymentQueryPort payments,
                             RiderEligibilityPort riderEligibility,
                             RiderProfileRepository riderProfiles,
                             RiderDocumentRepository riderDocuments,
                             NotificationPort notifications,
                             IdempotentCommandRepository idempotency,
                             DomainEventPublisher events,
                             AuditTrailPort audit,
                             OrderNumberGenerator identifiers,
                             TimeProvider time,
                             SecondhandGlobalSettingRepository secondhandSettings,
                             SecondhandMembershipEntitlementRepository membershipEntitlements,
                             StudentVerificationSnapshotPort studentVerifications,
                             SecondhandCreditRepository creditStore,
                             SecondhandFeeSnapshotRepository feeSnapshots,
                             com.feige.v2.commerce.port.SecondhandPayoutHoldSettingsRepository payoutHoldSettings,
                             com.feige.v2.commerce.port.SecondhandPayoutHoldRepository payoutHolds,
                             com.feige.v2.commerce.port.SecondhandSellerDebtRepository sellerDebts) {

        /** 收货码展示密文端口的应用侧别名（实现由基础设施用 AesGcmCipher 提供）。 */
        public interface ErrandReceiptServiceCipher extends
                com.feige.v2.commerce.application.ErrandReceiptCodeService.DisplayCipher {
        }

        public PortBundle {
            Objects.requireNonNull(secondhandOrders, "secondhandOrders");
            Objects.requireNonNull(secondhandListings, "secondhandListings");
            Objects.requireNonNull(errandOrders, "errandOrders");
            Objects.requireNonNull(errandEvidence, "errandEvidence");
            Objects.requireNonNull(errandEvidenceMedia, "errandEvidenceMedia");
            Objects.requireNonNull(errandLocations, "errandLocations");
            Objects.requireNonNull(errandReceiptCodes, "errandReceiptCodes");
            Objects.requireNonNull(receiptCodeCodec, "receiptCodeCodec");
            Objects.requireNonNull(receiptDisplayCipher, "receiptDisplayCipher");
            Objects.requireNonNull(errandDisputes, "errandDisputes");
            Objects.requireNonNull(errandPhoneWindows, "errandPhoneWindows");
            Objects.requireNonNull(reservations, "reservations");
            Objects.requireNonNull(settlements, "settlements");
            Objects.requireNonNull(payments, "payments");
            Objects.requireNonNull(riderEligibility, "riderEligibility");
            Objects.requireNonNull(riderProfiles, "riderProfiles");
            Objects.requireNonNull(riderDocuments, "riderDocuments");
            Objects.requireNonNull(notifications, "notifications");
            Objects.requireNonNull(idempotency, "idempotency");
            Objects.requireNonNull(events, "events");
            Objects.requireNonNull(audit, "audit");
            Objects.requireNonNull(identifiers, "identifiers");
            Objects.requireNonNull(time, "time");
            Objects.requireNonNull(secondhandSettings, "secondhandSettings");
            Objects.requireNonNull(membershipEntitlements, "membershipEntitlements");
            Objects.requireNonNull(studentVerifications, "studentVerifications");
            Objects.requireNonNull(creditStore, "creditStore");
            Objects.requireNonNull(feeSnapshots, "feeSnapshots");
            Objects.requireNonNull(payoutHoldSettings, "payoutHoldSettings");
            Objects.requireNonNull(payoutHolds, "payoutHolds");
            Objects.requireNonNull(sellerDebts, "sellerDebts");
        }
    }

    /** 用例入口：交付层只允许依赖本记录，不得自行 new 应用服务。 */
    public record CommerceServices(TradeApplicationService trades,
                                   ErrandApplicationService errands,
                                   ErrandEvidenceService evidence,
                                   ErrandLocationService location,
                                   ErrandReceiptCodeService receiptCodes,
                                   SecondhandListingApplicationService listings,
                                   RiderApplicationService riders,
                                   SecondhandPolicyApplicationService policy,
                                   SecondhandMembershipApplicationService membership,
                                   SecondhandCreditApplicationService credit,
                                   SecondhandPayoutHoldService payoutHolds,
                                   SecondhandSellerDebtService sellerDebts) {

        public CommerceServices {
            Objects.requireNonNull(trades, "trades");
            Objects.requireNonNull(errands, "errands");
            Objects.requireNonNull(evidence, "evidence");
            Objects.requireNonNull(location, "location");
            Objects.requireNonNull(receiptCodes, "receiptCodes");
            Objects.requireNonNull(listings, "listings");
            Objects.requireNonNull(riders, "riders");
            Objects.requireNonNull(policy, "policy");
            Objects.requireNonNull(membership, "membership");
            Objects.requireNonNull(credit, "credit");
            Objects.requireNonNull(payoutHolds, "payoutHolds");
            Objects.requireNonNull(sellerDebts, "sellerDebts");
        }
    }
}
