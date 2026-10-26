# Exhaustive static scan (2026-10-22)

- Files scanned: **2206**
- Lines tested against rule set: **496215**
- Note: every line of every in-scope file is tested by the regex rules; this is a mechanical first pass, not human line-by-line review.

| Rule | Severity | Hits |
|---|---:|---:|
| java-todo | P3 | 0 |
| java-catch-all | P2 | 30 |
| java-print | P3 | 0 |
| java-sleep | P2 | 5 |
| java-transactional | P2 | 0 |
| java-raw-sql-concat | P1 | 0 |
| java-tenant-from-request | P1 | 1304 |
| java-permit-all | P2 | 1 |
| java-http-url | P2 | 1 |
| java-process-exec | P1 | 0 |
| java-scheduled | P2 | 27 |
| java-async | P2 | 0 |
| java-synchronized | P2 | 5 |
| java-disabled | P1 | 0 |
| java-bigdecimal | P1 | 30 |
| java-secret-literal | P1 | 2 |
| java-uri-match | P2 | 13 |
| java-thread-pool | P2 | 4 |
| front-vhtml | P1 | 4 |
| front-eval | P1 | 0 |
| front-localstorage | P2 | 128 |
| front-console | P3 | 0 |
| front-todo | P3 | 12 |
| front-ts-escape | P2 | 15 |
| front-timer | P3 | 70 |
| front-http-url | P2 | 2 |
| config-placeholder | P1 | 32 |
| config-privileged | P1 | 0 |
| config-latest | P2 | 2 |
| config-all-interfaces | P2 | 3 |
| config-host-port | P2 | 5 |
| test-sleep | P2 | 11 |
| test-disabled | P1 | 0 |
| test-synchronized | P2 | 7 |
| test-mock-heavy | P3 | 471 |

## Samples

### java-catch-all (P2) — 30 hits

- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/channel/TianqueCallbackVerifier.java:70` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/channel/WechatPayGateway.java:708` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/channel/WechatPayGateway.java:718` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/channel/WechatPayGateway.java:726` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/channel/WechatPayGateway.java:737` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/channel/WechatPayV3CallbackVerifier.java:88` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/channel/WechatPayV3CallbackVerifier.java:113` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/ArbitrationDocCodec.java:43` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/ArbitrationDocCodec.java:65` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqSecondhandGlobalSettingRepository.java:187` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqSecondhandGlobalSettingRepository.java:259` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqForumSettingRepository.java:105` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqForumSettingRepository.java:117` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/event/JacksonEventCodec.java:63` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/event/JacksonEventCodec.java:79` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/event/JacksonEventCodec.java:100` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/event/JacksonEventCodec.java:114` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/event/JacksonEventCodec.java:127` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/notify/RedisWsNotificationChannelAdapter.java:65` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/rabbit/RabbitDeadLetterRedrive.java:74` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/rabbit/RabbitEventConsumer.java:143` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/ratelimit/HmacPrincipalHasher.java:50` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/security/HmacIndexer.java:59` } catch (Exception ex) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/security/JwtTokenAdapter.java:105` } catch (Exception ex) {
- `server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/pagination/CursorCodec.java:96` } catch (Exception ex) {
- `server-v2/feige-platform/src/main/java/com/feige/v2/platform/event/InboxConsumerTemplate.java:104` } catch (Exception ex) {
- `server-v2/feige-platform/src/main/java/com/feige/v2/platform/jobs/DurableJobRunner.java:88` } catch (Exception ex) {
- `server-v2/feige-platform/src/main/java/com/feige/v2/platform/lowcode/LowcodeSchemaPrecheck.java:169` } catch (Exception ex) {
- `server-v2/feige-platform/src/main/java/com/feige/v2/platform/lowcode/LowcodeSchemaPrecheck.java:566` if (value.has("createdAt")) try { Instant.parse(text(value, "createdAt")); } catch (Exception ex) { issues.add("releaseMeta.createdAt 必须是 RFC3339"); }
- `server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/AdminExportJobWorker.java:141` } catch (Exception ex) {

### java-sleep (P2) — 5 hits

- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/MoneyLockContentionGuard.java:92` Thread.sleep(millis);
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/http/ResilientHttp.java:153` Thread.sleep(Math.max(1, sleep));
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/rabbit/RabbitDeadLetterRedrive.java:92` Thread.sleep(200);
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/realtime/InMemoryRealtimeDelivery.java:341` Thread.sleep(5);
- `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/ai/V2AiController.java:497` Thread.sleep(POLL_BACKOFF_MILLIS);

### java-tenant-from-request (P1) — 1304 hits

- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/AdminSecurityAlertNotifier.java:55` List<PublicId> admins = resolveTenantAdmins(alert.tenantId());
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/AdminSecurityAlertNotifier.java:75` alert.tenantId(), adminId, null, action, KIND, "login_audit", alert.accountId(),
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/AdminSecurityAlertNotifier.java:83` alert.kind(), alert.tenantId(), alert.traceId(), ex);
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/AdminSecurityAlertNotifier.java:97` boolean schoolAdmin = m.role() == ActorRole.SCHOOL_ADMIN && m.schoolId() == tenantId;
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/CommerceSettlementWorker.java:195` command.tenantId(), command.aggregateId(), command.businessEventId(), fundsMoved,
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/CommerceSettlementWorker.java:199` new ErrandApplicationService.SettlementReceipt(command.tenantId(), command.aggregateId(),
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/CommerceSettlementWorker.java:230` errands.confirmRefund(new ErrandApplicationService.RefundReceipt(command.tenantId(),
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/CommerceSettlementWorker.java:235` secondhand.confirmRefund(new TradeApplicationService.RefundReceipt(command.tenantId(),
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/EventPayloads.java:67` Long tenantId = envelope.tenantId();
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/TradePaymentEventHandler.java:85` facts.tenantId(), facts.orderId(), facts.paymentId(), facts.paidAmount(),
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/TradePaymentEventHandler.java:91` facts.tenantId(), facts.orderId(), facts.paymentId(), facts.paidAmount(),
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/TradePaymentEventHandler.java:99` facts.tenantId(), facts.orderId(), facts.paidAmount().minor(), facts.succeededAt()));
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/AddressBookApplicationService.java:59` return addresses.listActive(actor.tenantId(), actor.actorId());
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/AddressBookApplicationService.java:70` long existing = addresses.countActive(actor.tenantId(), actor.actorId());
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/AddressBookApplicationService.java:75` AddressBookEntry entry = AddressBookEntry.newEntry(PublicId.random(), actor.tenantId(), actor.actorId(),
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/AddressBookApplicationService.java:80` addresses.clearDefaultsExcept(actor.tenantId(), actor.actorId(), entry.id(), now);
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/AddressBookApplicationService.java:107` addresses.clearDefaultsExcept(actor.tenantId(), actor.actorId(), id, now);
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/AddressBookApplicationService.java:128` addresses.clearDefaultsExcept(actor.tenantId(), actor.actorId(), id, now);
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/AddressBookApplicationService.java:145` addresses.touchUsed(actor.tenantId(), actor.actorId(), id, time.now());
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/AddressBookApplicationService.java:157` AddressBookEntry existing = addresses.findActive(actor.tenantId(), actor.actorId(), id)
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/AddressBookApplicationService.java:160` addresses.softDelete(actor.tenantId(), actor.actorId(), id, time.now());
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/AddressBookApplicationService.java:162` addresses.promoteFirstToDefault(actor.tenantId(), actor.actorId(), time.now());
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/AddressBookApplicationService.java:171` return addresses.findActive(actor.tenantId(), actor.actorId(), id)
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandCompletionService.java:180` ErrandOrder order = load(command.tenantId(), command.orderId());
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandCompletionService.java:189` policy.riderEarning(order.fee()), evidenceSummary(command.tenantId(), command.orderId()),
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandCompletionService.java:204` ErrandOrder order = load(task.tenantId(), task.orderId());
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandCompletionService.java:211` var evidenceEvaluation = evidenceService.evaluate(order.tenantId(), order.orderId(),
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandCompletionService.java:213` && evidenceService.evaluate(order.tenantId(), order.orderId(),
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandCompletionService.java:249` evidenceSummary(order.tenantId(), order.orderId()), policy.riderEarning(order.fee()),
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandCompletionService.java:293` var summary = locationService.summary(order.tenantId(), order.orderId(), systemViewer(order.tenantId()));

### java-permit-all (P2) — 1 hits

- `server-v2/feige-web/src/main/java/com/feige/v2/web/config/V2WebConfiguration.java:229` .anyRequest().permitAll())

### java-http-url (P2) — 1 hits

- `server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/AdSlot.java:83` if (!(lowered.startsWith("https://") || lowered.startsWith("http://"))) {

### java-scheduled (P2) — 27 hits

- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2CommerceConfiguration.java:738` /** 独立 Bean 承载 @Scheduled，便于单测直接调 refresh 而不起调度（同 EventBacklogRefresher）。 */
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2ContentConfiguration.java:339` /** 独立 Bean 承载 @Scheduled，便于单测直接调 refresh 而不起调度（同 EventBacklogRefresher）。 */
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2EventOperationsConfiguration.java:53` /** 独立 Bean 承载 @Scheduled，便于单测直接调 refresh 而不起调度。 */
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2EventOperationsConfiguration.java:68` @Scheduled(fixedDelayString = "${feige.v2.events.backlog.poll-interval:15s}")
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2OutboxDispatcherConfiguration.java:20` * 与 {@code feige.v2.events.outbox.*} 配置拼成可被 {@code @Scheduled} 驱动的 worker。
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2PlatformConfiguration.java:605` * <p>独立 Bean 承载 {@code @Scheduled}，便于单测直接调 {@code sweep()} 而不起调度
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/AdminExportJobDispatcher.java:36` @Scheduled(fixedDelayString = "${feige.v2.admin.export.poll-interval:5s}")
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/AiRecoveryDispatcher.java:39` @Scheduled(fixedDelayString = "${feige.v2.ai.recovery.poll-interval:30s}")
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/CommerceSettlementWorker.java:131` @Scheduled(fixedDelayString = "${feige.v2.commerce.settlement.poll-interval:2s}")
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/CommerceTimeoutDispatcher.java:135` @Scheduled(fixedDelayString = "${feige.v2.commerce.timeout.poll-interval:30s}")
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/ContentIdempotencyPurgeWorker.java:34` @Scheduled(fixedDelayString = "${feige.v2.content.idempotency-purge.interval-ms:3600000}",
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/ContentScheduledPublishDispatcher.java:74` @Scheduled(fixedDelayString = "${feige.v2.content.scheduled-publish.poll-interval:30s}",
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/ErrandEvidenceReconciliationWorker.java:41` @Scheduled(fixedDelayString = "${feige.v2.commerce.evidence-reconcile.interval-ms:120000}",
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/ErrandEvidenceRetentionWorker.java:42` @Scheduled(fixedDelayString = "${feige.v2.commerce.evidence-retention.interval-ms:3600000}",
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/ErrandLocationSweepWorker.java:32` @Scheduled(fixedDelayString = "${feige.v2.commerce.location-sweep.interval-ms:60000}",
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/EventBacklogGauges.java:20` * 容器做桥：{@code refresh()}（@Scheduled，15s 级）把探针结果写进 {@link ConcurrentHashMap}
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/ImRetentionDestroyWorker.java:31` @Scheduled(fixedDelayString = "${feige.v2.social.im-destroy.interval-ms:600000}",
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/LoginAuditRetentionWorker.java:60` @Scheduled(fixedDelayString = "${feige.v2.identity.login-audit.purge-interval-ms:3600000}",
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/MediaReclaimWorker.java:55` @Scheduled(fixedDelayString = "${feige.v2.platform.media-reclaim.interval-ms:1800000}",
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/MoneyJobDispatcher.java:134` @Scheduled(fixedDelayString = "${feige.v2.events.jobs.poll-interval:1s}")
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/OutboxDispatcher.java:53` @Scheduled(fixedDelayString = "${feige.v2.events.outbox.poll-interval:500ms}")
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/OutboxPurgeWorker.java:49` @Scheduled(fixedDelayString = "${feige.v2.events.outbox.purge.interval-ms:3600000}",
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/PlatformJobDispatcher.java:63` @Scheduled(fixedDelayString = "${feige.v2.events.jobs.poll-interval:1s}")
- `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/SecondhandQuotaGuardWorker.java:40` @Scheduled(fixedDelayString = "${feige.v2.commerce.quota-guard.interval-ms:3600000}",
- `server-v2/feige-bootstrap/src/main/resources/db/migration/V54__content_scheduled_publish.sql:6` -- ContentScheduledPublishDispatcher（@Scheduled 扫描）经 publishIfDue 的 CAS 翻 PUBLISHED。
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLocationService.java:236` * （feige-bootstrap，{@code @Scheduled} 默认每 60s 一轮，与超时分发器同款薄壳）。
- `server-v2/feige-web/src/main/java/com/feige/v2/web/sse/AdminReviewNotificationHub.java:224` @Scheduled(fixedDelay = 15_000L)

### java-synchronized (P2) — 5 hits

- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/event/InMemoryEventTransport.java:52` synchronized (recent) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/event/InMemoryEventTransport.java:67` synchronized (recent) {
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/search/ElasticsearchSearchAdapter.java:95` synchronized (probeLock) {
- `server-v2/feige-web/src/main/java/com/feige/v2/web/sse/AdminReviewNotificationHub.java:76` /** 每 (租户, 管理员) 的在线订阅计数；与 subscribers 同步增删（synchronized(this)）。 */
- `server-v2/feige-web/src/main/java/com/feige/v2/web/sse/AdminReviewNotificationHub.java:166` synchronized (this) {

### java-bigdecimal (P1) — 30 hits

- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLocationService.java:96` String consentTextVersion, double latitude,
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLocationService.java:97` double longitude, int accuracyMeters,
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLocationService.java:151` double latitude, double longitude, int accuracyMeters,
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLocationService.java:255` private Point validatePoint(double latitude, double longitude, int accuracyMeters, Instant capturedAt) {
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLocationService.java:258` // 于是任意 double（含 NaN / ±Infinity）都能落库成"可信定位"。NaN 与 ±Infinity 会被这两个
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLocationService.java:283` private static double round(double value, int decimals) {
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLocationService.java:284` double factor = Math.pow(10, decimals);
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandLocationTrack.java:31` public record Point(double latitude, double longitude, int accuracyMeters, Instant capturedAt) {
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandLocationTrack.java:47` public double distanceMetersTo(Point other) {
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandLocationTrack.java:48` double earthRadiusM = 6_371_000d;
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandLocationTrack.java:49` double dLat = Math.toRadians(other.latitude - latitude);
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandLocationTrack.java:50` double dLng = Math.toRadians(other.longitude - longitude);
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandLocationTrack.java:51` double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandOrder.java:264` double latitude, double longitude, int accuracyMeters, Instant capturedAt) {
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandFeeCalculator.java:3` import java.math.BigDecimal;
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandFeeCalculator.java:13` private static final BigDecimal BPS = BigDecimal.valueOf(10_000);
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandFeeCalculator.java:40` return BigDecimal.valueOf(baseRate)
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandFeeCalculator.java:41` .multiply(BPS.subtract(BigDecimal.valueOf(discountBps)))
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandFeeCalculator.java:47` return BigDecimal.valueOf(amountMinor)
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandFeeCalculator.java:48` .multiply(BigDecimal.valueOf(rateBps))
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandFeeSnapshot.java:57` long payout = java.math.BigDecimal.valueOf(sellerNet.minor())
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandFeeSnapshot.java:58` .multiply(java.math.BigDecimal.valueOf(heldBalance.minor()))
- `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/policy/SecondhandFeeSnapshot.java:59` .divide(java.math.BigDecimal.valueOf(buyerTotal.minor()), 0, java.math.RoundingMode.HALF_UP)
- `server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/money/Money.java:3` import java.math.BigDecimal;
- `server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/money/Money.java:11` * <p>V2 禁止用 double/float 表示金额；任何跨币种运算直接失败。
- `server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/money/Money.java:36` public static Money ofDecimal(BigDecimal yuan, String currency) {
- `server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/money/Money.java:41` BigDecimal scaled = yuan.movePointRight(2);
- `server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/money/Money.java:49` return ofDecimal(new BigDecimal(text), currency);
- `server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/money/Money.java:52` public BigDecimal decimal() {
- `server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/money/Money.java:53` return BigDecimal.valueOf(minor).movePointLeft(2);

### java-secret-literal (P1) — 2 hits

- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/identity/JooqAccountRepository.java:110` static final String KIND_PASSWORD = "PASSWORD";
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/identity/JooqCredentialRepository.java:105` static final String KIND_PASSWORD = "PASSWORD";

### java-uri-match (P2) — 13 hits

- `server-v2/feige-web/src/main/java/com/feige/v2/web/error/RestErrorHandler.java:47` log.error("V2 服务端错误 code={} path={}", code.code(), request.getRequestURI(), ex);
- `server-v2/feige-web/src/main/java/com/feige/v2/web/error/RestErrorHandler.java:49` log.warn("V2 请求被拒 code={} path={} detail={}", code.code(), request.getRequestURI(), ex.detail());
- `server-v2/feige-web/src/main/java/com/feige/v2/web/error/RestErrorHandler.java:113` log.warn("V2 请求参数非法 path={}", request.getRequestURI(), ex);
- `server-v2/feige-web/src/main/java/com/feige/v2/web/error/RestErrorHandler.java:150` log.error("V2 未预期异常 path={}", request.getRequestURI(), ex);
- `server-v2/feige-web/src/main/java/com/feige/v2/web/security/AdminIpWhitelistFilter.java:59` String path = normalizedPath(request.getRequestURI());
- `server-v2/feige-web/src/main/java/com/feige/v2/web/security/AdminPermissionInterceptor.java:182` String rawPath = request.getRequestURI();
- `server-v2/feige-web/src/main/java/com/feige/v2/web/security/AdminPermissionInterceptor.java:244` * 段参数</b>的路径段，而 {@code request.getRequestURI()} 是未解码的原始串。坐标不一致时
- `server-v2/feige-web/src/main/java/com/feige/v2/web/security/CallbackIpAllowlistFilter.java:78` String rawPath = request.getRequestURI();
- `server-v2/feige-web/src/main/java/com/feige/v2/web/security/V2AuthenticationFilter.java:70` log.warn("令牌验签失败 code={} path={}", ex.errorCode().code(), request.getRequestURI());
- `server-v2/feige-web/src/main/java/com/feige/v2/web/security/V2AuthenticationFilter.java:78` return isPublicPath(publicPaths, request.getRequestURI());
- `server-v2/feige-web/src/main/java/com/feige/v2/web/security/V2GatewayGateFilter.java:88` String path = request.getRequestURI();
- `server-v2/feige-web/src/main/java/com/feige/v2/web/security/V2RateLimitFilter.java:89` Rule rule = match(rules, request.getRequestURI());
- `server-v2/feige-web/src/main/java/com/feige/v2/web/security/V2RateLimitFilter.java:104` log.warn("限流存储不可用，本次放行 scope={} path={}", rule.scope(), request.getRequestURI(), ex);

### java-thread-pool (P2) — 4 hits

- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/realtime/InMemoryRealtimeDelivery.java:249` this.worker = new Thread(this::drain, "social-realtime-" + sequence);
- `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/ai/V2AiController.java:119` this(ai, wallets, profiles, modelDefault, Executors.newThreadPerTaskExecutor(
- `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/ai/V2AiController.java:127` this(ai, wallets, profiles, "feige-default", Executors.newThreadPerTaskExecutor(
- `server-v2/feige-web/src/main/java/com/feige/v2/web/sse/AdminReviewNotificationHub.java:113` Thread thread = new Thread(task, "admin-review-sse-fanout");

### front-vhtml (P1) — 4 hits

- `apps/mini-program/src/app.h5.spec.ts:82` document.body.innerHTML = ''
- `apps/mini-program/src/app.h5.spec.ts:477` document.body.innerHTML = ''
- `apps/mini-program/src/app.h5.spec.ts:483` document.body.innerHTML = ''
- `apps/mini-program/src/v2/shared/pull-refresh-gesture.spec.ts:33` document.body.innerHTML = ''

### front-localstorage (P2) — 128 hits

- `apps/mini-program/src/app.h5.spec.ts:4` * 导航配置解析（localStorage 版本化）与 DOMContentLoaded 延迟挂载。
- `apps/mini-program/src/app.h5.spec.ts:44` // 环境兼容：本机 Node 26 的全局 localStorage 与 jsdom window 组合下可能缺失
- `apps/mini-program/src/app.h5.spec.ts:47` if (!window.localStorage) {
- `apps/mini-program/src/app.h5.spec.ts:49` Object.defineProperty(window, 'localStorage', {
- `apps/mini-program/src/app.h5.spec.ts:86` window.localStorage.clear()
- `apps/mini-program/src/app.h5.spec.ts:175` window.localStorage.setItem(NAV_CONFIG_KEY, JSON.stringify([
- `apps/mini-program/src/app.h5.spec.ts:459` window.localStorage.setItem(NAV_CONFIG_KEY, JSON.stringify([
- `apps/mini-program/src/app.h5.spec.ts:472` window.localStorage.setItem(NAV_CONFIG_KEY, '{not json')
- `apps/mini-program/src/app.h5.spec.ts:478` window.localStorage.setItem(NAV_CONFIG_KEY, JSON.stringify({ items: [] }))
- `apps/mini-program/src/app.h5.spec.ts:484` window.localStorage.setItem(NAV_CONFIG_KEY, JSON.stringify([
- `apps/mini-program/src/app.h5.spec.ts:498` window.localStorage.setItem(NAV_CONFIG_KEY, JSON.stringify(many))
- `apps/mini-program/src/app.h5.spec.ts:504` window.localStorage.setItem(NAV_CONFIG_KEY, JSON.stringify([
- `apps/mini-program/src/app.ts:78` // 配置由可视化编辑器按版本写入 localStorage['feige_nav_config_v1']（items 1~5，每项超链接到页面路由）；
- `apps/mini-program/src/app.ts:125` const raw = localStorage.getItem('feige_nav_config_v1')
- `apps/mini-program/src/v2/i18n/i18n.spec.ts:23` * 运行时通过全局 `wx`（weapp）/ localStorage（H5）访问存储，不静态 import Taro
- `apps/mini-program/src/v2/i18n/i18n.spec.ts:373` // 持久化走平台存储（wx/localStorage），重进后沿用
- `apps/mini-program/src/v2/i18n/index.ts:51` *  - H5：`window.localStorage` / `navigator.language`（Taro H5 存储同样落在 localStorage）；
- `apps/mini-program/src/v2/i18n/index.ts:70` if (typeof window !== 'undefined' && window.localStorage) return window.localStorage.getItem(key)
- `apps/mini-program/src/v2/i18n/index.ts:84` if (typeof window !== 'undefined' && window.localStorage) window.localStorage.setItem(key, value)
- `apps/mini-program/src/v2/pages/editor-preview-v3/index.spec.ts:15` // 环境兼容（Node 26 + jsdom 下 window.localStorage 可能缺失；CI Node 22 正常）：
- `apps/mini-program/src/v2/pages/editor-preview-v3/index.spec.ts:17` if (!window.localStorage) {
- `apps/mini-program/src/v2/pages/editor-preview-v3/index.spec.ts:19` Object.defineProperty(window, 'localStorage', {
- `apps/mini-program/src/v2/pages/editor-preview-v3/index.spec.ts:109` window.localStorage.clear()
- `apps/mini-program/src/v2/pages/shared/FeigeEmojiPicker.spec.ts:10` // 环境兼容（Node 26 + jsdom 下 window.localStorage 可能缺失；CI Node 22 正常）：
- `apps/mini-program/src/v2/pages/shared/FeigeEmojiPicker.spec.ts:12` if (!window.localStorage) {
- `apps/mini-program/src/v2/pages/shared/FeigeEmojiPicker.spec.ts:14` Object.defineProperty(window, 'localStorage', {
- `apps/mini-program/src/v2/pages/shared/FeigeEmojiPicker.spec.ts:34` window.localStorage.clear()
- `apps/mini-program/src/v2/pages/shared/FeigeEmojiPicker.spec.ts:69` // 持久化：重挂载后最近使用仍在（localStorage 通道）
- `apps/mini-program/src/v2/pages/shared/FeigeEmojiPicker.spec.ts:80` expect(JSON.parse(window.localStorage.getItem(RECENT_KEY)!)).toEqual(['😁'])
- `apps/mini-program/src/v2/services/api/client.spec.ts:335` vi.stubGlobal('localStorage', memoryStorage())

### front-todo (P3) — 12 hits

- `apps/mini-program/src/v2/pages/content-detail/index.vue:2231` /** 管理动作统一出口：成功 toast、失败把服务端原因（或 TODO 未接入原因）原样上屏。 */
- `apps/mini-program/src/v2/pages/feed/index.vue:490` /** 管理动作统一出口：成功 toast、失败把服务端原因（或 TODO 未接入原因）原样上屏。 */
- `apps/mini-program/src/v2/pages/profile/index.vue:15` <!-- 账号受限状态卡（被禁言/被拉黑本人视角）：TODO(backend) 等 /auth/me 下发受限字段后由 store 驱动 -->
- `apps/mini-program/src/v2/pages/profile/index.vue:319` // ---------- 账号受限状态（被禁言/被拉黑本人视角，TODO(backend) 等 /auth/me 下发字段后由 store 驱动） ----------
- `apps/mini-program/src/v2/pages/shared/account-restriction.ts:8` * <p>TODO(backend)：契约 /auth/me 尚未下发 muteUntil / banned 字段；后端上线后由
- `apps/admin/src/v2/views/content-review/index.vue:36` <!-- 批量处置工具栏（2026-10-17）：勾选后出现；端点后端开发中，提交打到 TODO 桩。 -->
- `apps/admin/src/v2/views/content-review/index.vue:616` * TODO(audit): 服务端治理视角审计矩阵接入后，这里应改为调用一个显式审计接口
- `apps/admin/src/v2/views/overview/index.vue:895` // 并明确标注 TODO——等后端在 stats/overview 补异常订单存量字段后切换。
- `apps/admin/src/v2/views/users/index.vue:173` 提交打到 admin.ts 的 TODO 桩函数，接通前如实提示"接口待接通"，不发假请求。 -->
- `apps/admin/src/v2/views/users/index.vue:303` <!-- 禁言 / 拉黑（2026-10-17 骨架）：端点后端开发中，对话框已点焊，提交打到 TODO 桩。 -->
- `apps/admin/src/v2/views/users/index.vue:317` <!-- 行为时间线（2026-10-17）：论坛帖子已接服务端；评论/跑腿/二手是 TODO 桩，切到才加载。 -->
- `apps/admin/src/v2/views/users/index.vue:741` // 对话框、时长/原因表单与调用链已点焊好；提交打到 admin.ts 的 TODO 桩函数——桩函数在接通前

### front-ts-escape (P2) — 15 hits

- `apps/mini-program/src/v2/shared/clipboard.spec.ts:37` vi.stubGlobal('window', undefined as any)
- `apps/mini-program/src/v2/stores/locale.spec.ts:76` // @ts-expect-error 非法值必须被运行时拒绝
- `apps/admin/src/layout/layout-views.spec.ts:86` expect((window as any).__toggleDarkMode).toBeDefined()
- `apps/admin/src/layout/layout-views.spec.ts:87` expect(typeof (window as any).__toggleDarkMode).toBe('function')
- `apps/admin/src/v2/api/contract-shape.spec.ts:6` * `@ts-expect-error` 是双向的：现在缺字段必须编译不过，将来有人把契约改成可选，
- `apps/admin/src/v2/api/contract-shape.spec.ts:23` // @ts-expect-error 缺 expectedVersion 的审核请求不合法（乐观锁不许被静默跳过）
- `apps/admin/src/v2/api/contract-shape.spec.ts:25` // @ts-expect-error 缺 expectedVersion 的拒绝请求不合法
- `apps/admin/src/v2/api/contract-shape.spec.ts:27` // @ts-expect-error 缺 expectedVersion 的撤销请求不合法
- `apps/admin/src/v2/api/contract-shape.spec.ts:35` // @ts-expect-error 口令不是数字：不能把一次性口令当 int 传
- `apps/admin/src/v2/api/contract-shape.spec.ts:46` // @ts-expect-error 缺 expectedVersion 的策略覆盖会吞掉并发改动
- `apps/admin/src/v2/api/contract-shape.spec.ts:49` // @ts-expect-error 切换目标是 TenantId 线格式（十进制字符串），不是 number
- `apps/admin/src/v2/api/contract-shape.spec.ts:66` // @ts-expect-error 缺设备两件套的登录请求不合法（服务端 sameDevice 无从判定）
- `apps/admin/src/v2/api/contract-shape.spec.ts:68` // @ts-expect-error trustDevice 已从契约删除：V2 没有设备信任判定，留着等于让客户端以为填了会生效
- `apps/admin/src/v2/api/contract-shape.spec.ts:72` // @ts-expect-error homeSchoolId 是 TenantId 线格式，不是 number
- `apps/admin/src/v2/views/verification-review/index.spec.ts:9` * 以 @ts-expect-error 全局钉住，本文件不重复；这里钉的是"页面在运行时真的带上了它"。

### front-timer (P3) — 70 hits

- `apps/mini-program/src/v2/lowcode/render/components/LowcodeActivityCountdown.vue:17` onMounted(() => { timer = setInterval(() => { now.value = Date.now() }, 1000) })
- `apps/mini-program/src/v2/pages/chat/index.spec.ts:477` await new Promise((resolve) => setTimeout(resolve, 3_400))
- `apps/mini-program/src/v2/pages/chat/index.vue:251` const timer = setTimeout(() => {
- `apps/mini-program/src/v2/pages/chat/index.vue:297` wsReconnectTimer = setTimeout(() => {
- `apps/mini-program/src/v2/pages/chat/index.vue:328` wsPingTimer = setInterval(() => {
- `apps/mini-program/src/v2/pages/chat/index.vue:427` heartPopTimer = setTimeout(() => { heartPopping.value = false }, 450)
- `apps/mini-program/src/v2/pages/chat/index.vue:732` pollTimer = setInterval(() => {
- `apps/mini-program/src/v2/pages/editor-preview-v3/index.vue:286` actionTimer = setTimeout(() => { actionMessage.value = '' }, 1800)
- `apps/mini-program/src/v2/pages/feed/index.spec.ts:734` await new Promise((resolve) => setTimeout(resolve, 760))
- `apps/mini-program/src/v2/pages/feed/index.spec.ts:741` await new Promise((resolve) => setTimeout(resolve, 320))
- `apps/mini-program/src/v2/pages/feed/index.spec.ts:835` await new Promise((resolve) => { setTimeout(resolve, 0) })
- `apps/mini-program/src/v2/pages/feed/index.spec.ts:841` await new Promise((resolve) => { setTimeout(resolve, 0) })
- `apps/mini-program/src/v2/pages/feed/index.vue:573` Taro.nextTick(() => setTimeout(() => drawWeappPoster(item), 120))
- `apps/mini-program/src/v2/pages/feed/index.vue:995` setTimeout(() => {
- `apps/mini-program/src/v2/pages/feed/index.vue:1003` mediaNavTimer = setTimeout(() => {
- `apps/mini-program/src/v2/pages/publish/index.spec.ts:823` await new Promise((resolve) => { setTimeout(resolve, 600) })
- `apps/mini-program/src/v2/pages/publish/index.vue:485` setTimeout(() => { draftSaveFlashArmed = true }, 900)
- `apps/mini-program/src/v2/pages/publish/index.vue:487` uploadHeartbeatTimer = setInterval(sweepStaleUploads, 2000)
- `apps/mini-program/src/v2/pages/publish/index.vue:678` draftSavedTimer = setTimeout(() => {
- `apps/mini-program/src/v2/pages/publish/index.vue:764` formDraftTimer = setTimeout(writeFormDraft, DRAFT_SAVE_DELAY)
- `apps/mini-program/src/v2/pages/publish/index.vue:774` mediaDraftTimer = setTimeout(writeMediaDraft, DRAFT_SAVE_DELAY)
- `apps/mini-program/src/v2/pages/shared/FeigeBottomSheet.vue:96` closeTimer = setTimeout(() => {
- `apps/mini-program/src/v2/pages/shared/FeigeEmojiPicker.vue:102` holdTimer = setTimeout(() => {
- `apps/mini-program/src/v2/pages/shared/FeigeEmojiPicker.vue:104` repeatTimer = setInterval(() => emit('backspace'), REPEAT_INTERVAL_MS)
- `apps/mini-program/src/v2/pages-trade/dm-new/index.vue:90` searchTimer = setTimeout(() => {
- `apps/mini-program/src/v2/pages-trade/errand-order/index.vue:526` minuteTimer = setInterval(() => {
- `apps/mini-program/src/v2/pages-trade/errand-order/index.vue:1387` heartbeatTimers.set(target.id, setInterval(() => {
- `apps/mini-program/src/v2/pages-trade/errand-publish/index.vue:354` setTimeout(() => {
- `apps/mini-program/src/v2/pages-trade/listing-publish/index.vue:440` draftSaveTimer = setTimeout(() => {
- `apps/mini-program/src/v2/services/api/client.spec.ts:377` const other = setInterval(

### front-http-url (P2) — 2 hits

- `apps/mini-program/src/app.ts:135` `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="${color}"><path d="${d}"/></svg>`
- `apps/mini-program/src/custom-tab-bar/index.js:74` const svg = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="' + color + '"><path d="' + path + '"/></svg>'

### config-placeholder (P1) — 32 hits

- `k8s-v2/base/backend-configmap.yaml:35` # 2026-10-20 R-07 审计把两个 overlay 里残留的注入（production 的 REPLACE_ME、
- `k8s-v2/base/backend-secret.example.yaml:30` SPRING_DATASOURCE_PASSWORD: "REPLACE_ME_FROM_KMS:feige-v2/db/app"
- `k8s-v2/base/backend-secret.example.yaml:31` SPRING_DATA_REDIS_PASSWORD: "REPLACE_ME_FROM_KMS:feige-v2/redis"
- `k8s-v2/base/backend-secret.example.yaml:32` SPRING_RABBITMQ_PASSWORD: "REPLACE_ME_FROM_KMS:feige-v2/rabbitmq"
- `k8s-v2/base/backend-secret.example.yaml:33` ES_PASSWORD: "REPLACE_ME_FROM_KMS:feige-v2/es"
- `k8s-v2/base/backend-secret.example.yaml:34` ES_APP_PASSWORD: "REPLACE_ME_FROM_KMS:feige-v2/es-app"
- `k8s-v2/base/backend-secret.example.yaml:36` JWT_ACCESS_SECRET: "REPLACE_ME_FROM_KMS:feige-v2/jwt-access"
- `k8s-v2/base/backend-secret.example.yaml:37` JWT_REFRESH_SECRET: "REPLACE_ME_FROM_KMS:feige-v2/jwt-refresh"
- `k8s-v2/base/backend-secret.example.yaml:38` PHONE_HMAC_SECRET: "REPLACE_ME_FROM_KMS:feige-v2/phone-hmac"
- `k8s-v2/base/backend-secret.example.yaml:39` RSA_PRIVATE_KEY: "REPLACE_ME_FROM_KMS:feige-v2/rsa-private-key"
- `k8s-v2/base/backend-secret.example.yaml:40` SCHOOL_ENCRYPT_AES_KEY: "REPLACE_ME_FROM_KMS:feige-v2/school-aes"
- `k8s-v2/base/backend-secret.example.yaml:49` WECHAT_API_V3_KEY: "REPLACE_ME_FROM_KMS:feige-v2/wechat-api-v3-key"
- `k8s-v2/base/backend-secret.example.yaml:50` WECHAT_MERCHANT_PRIVATE_KEY_PEM: "REPLACE_ME_FROM_KMS:feige-v2/wechat-merchant-private-key-pem"
- `k8s-v2/base/backend-secret.example.yaml:51` WECHAT_PLATFORM_CERT_PEM: "REPLACE_ME_FROM_KMS:feige-v2/wechat-platform-cert-pem"
- `k8s-v2/base/backend-secret.example.yaml:52` TIANQUE_MCH_KEY: "REPLACE_ME_FROM_KMS:feige-v2/tianque-mch-key"
- `k8s-v2/base/backend-secret.example.yaml:54` # 与支付密钥分开轮换；保持 REPLACE_ME 即微信登陆 503 fail-closed（H5 账密不受影响）。
- `k8s-v2/base/backend-secret.example.yaml:56` FEIGE_V2_IDENTITY_WECHAT_APP_SECRET: "REPLACE_ME_FROM_KMS:feige-v2/identity-wechat-app-secret"
- `k8s-v2/base/backend-secret.example.yaml:58` ALERT_DINGTALK_SECRET: "REPLACE_ME_FROM_KMS:feige-v2/dingtalk-secret"
- `k8s-v2/base/backend-secret.example.yaml:59` SENTRY_DSN: "REPLACE_ME_FROM_KMS:feige-v2/sentry-dsn"
- `k8s-v2/overlays/production/backend-config-patch.yaml:30` # 2026-10-20 审计 R-07：原生产 overlay 这里只有一行 REPLACE_ME 占位值，从未被消费，
- `k8s-v2/overlays/production/callbacks-ingress.yaml:11` #   1. `REPLACE_ME_PAYMENT_CALLBACK_CIDRS` 必须替换为微信支付/天阙官方公告的真实 CIDR，
- `k8s-v2/overlays/production/callbacks-ingress.yaml:26` nginx.ingress.kubernetes.io/whitelist-source-range: "REPLACE_ME_PAYMENT_CALLBACK_CIDRS"
- `scripts/v2/blue-green-deploy.ps1:229` # 生产门禁必须带 -Strict：REPLACE_ME 占位符等"带病清单"只在 Strict 下判 FAIL，
- `scripts/v2/payment-sandbox-harness.mjs:28` const PLACEHOLDER = /(?:REPLACE_ME|CHANGE_ME|__FROM_KMS__|YOUR[_-]?(?:TOKEN|KEY)|example\.(?:com|invalid))/i
- `scripts/v2/payment-sandbox-harness.spec.mjs:61` FEIGE_PAYMENT_SANDBOX_CERT_SERIAL: 'REPLACE_ME_CERT',
- `scripts/v2/verify-deploy.ps1:125` if ([string]::IsNullOrWhiteSpace($value) -or $value -match '^(REPLACE_ME|CHANGE_ME|__FROM_KMS__)') {
- `scripts/v2/verify-deploy.ps1:431` # （ConfigMap 里的 REPLACE_ME_* 是**非敏感**占位，属于预期，见 README 第 3 节）
- `scripts/v2/verify-deploy.ps1:437` $unreplaced = [regex]::Matches($k8sText, '(?:REPLACE_ME_[A-Z_]+|CHANGE_ME|__FROM_KMS__)')
- `scripts/v2/verify-deploy.ps1:440` Add-Check 'k8s 非敏感占位待替换' $placeholderStatus ("{0} 处生产占位符（REPLACE_ME_* / Secret-KMS 路径等）必须在部署前替换" -f $unreplaced.Count)
- `scripts/v2/verify-deploy.ps1:506` if ($r13Callback.Success -and $r13Callback.Groups[1].Value -match 'REPLACE_ME|CHANGE_ME|__FROM_KMS__') {

### config-latest (P2) — 2 hits

- `k8s-v2/base/kustomization.yaml:35` # 镜像不在此处钉版本：base 里写的是占位名 feige-v2-backend:latest，
- `scripts/v2/blue-green-deploy.ps1:245` if ($Image -match ':latest$' -or $Image -notmatch '[:@]') {

### config-all-interfaces (P2) — 3 hits

- `docker-v2/alertbridge/server.mjs:4` createServer(config).listen(config.port, '0.0.0.0', () => {
- `k8s-v2/base/network-policy.yaml:61` cidr: 0.0.0.0/0
- `k8s-v2/base/network-policy.yaml:63` - 10.0.0.0/8

### config-host-port (P2) — 5 hits

- `docker-v2/docker-compose.yml:309` - "9000:9000"
- `docker-v2/docker-compose.yml:569` - "80:80"
- `docker-v2/docker-compose.yml:570` - "443:443"
- `docker-v2/docker-compose.yml:572` - "8080:8080"
- `scripts/v2/check-metric-emission.mjs:1436` - "3000:3000"

### test-sleep (P2) — 11 hits

- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/e2e/V2ChatRealtimeE2EIT.java:114` Thread.sleep(50);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/e2e/V2ContentSocialE2EIT.java:311` Thread.sleep(100L);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/e2e/V2EndToEndFixture.java:649` Thread.sleep(200);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/e2e/V2EventBackedE2EIT.java:606` Thread.sleep(millis);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/events/DeadLetterReplayIT.java:346` Thread.sleep(100);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/events/EventDeliveryIT.java:346` Thread.sleep(100);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/identity/LoginLockoutVerticalSliceIT.java:275` Thread.sleep(LOCK_FOR.toMillis() + 500);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/infra/ClamAvVirusScanIT.java:68` Thread.sleep(5_000);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/realtime/WsChatSessionBridgeTest.java:114` Thread.sleep(5);
- `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/ai/HttpAiGatewayAdapterTest.java:163` Thread.sleep(20);
- `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/realtime/InMemoryRealtimeDeliveryTest.java:207` Thread.sleep(5);

### test-synchronized (P2) — 7 hits

- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/money/MoneyTopUpBizChainIT.java:129` synchronized (events) {
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/money/MoneyTopUpBizChainIT.java:302` synchronized (events) {
- `server-v2/feige-money/src/test/java/com/feige/v2/money/SameKeyCreatePaymentConcurrencyTest.java:190` synchronized (this) {
- `server-v2/feige-money/src/test/java/com/feige/v2/money/SameKeyCreatePaymentConcurrencyTest.java:208` synchronized (this) {
- `server-v2/feige-money/src/test/java/com/feige/v2/money/SameKeyCreatePaymentConcurrencyTest.java:217` synchronized (this) {
- `server-v2/feige-platform/src/test/java/com/feige/v2/platform/TestDoubles.java:144` synchronized (sent) {
- `server-v2/feige-platform/src/test/java/com/feige/v2/platform/TestDoubles.java:150` synchronized (sent) {

### test-mock-heavy (P3) — 471 hits

- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/config/CommerceContextWiringTest.java:75` return org.mockito.Mockito.mock(org.jooq.DSLContext.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/config/CommerceContextWiringTest.java:81` return org.mockito.Mockito.mock(com.feige.v2.platform.port.SettlementGateway.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/config/CommerceContextWiringTest.java:87` return org.mockito.Mockito.mock(com.feige.v2.identity.application.StudentVerificationApplicationService.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/config/CommerceContextWiringTest.java:99` return org.mockito.Mockito.mock(com.feige.v2.platform.port.SearchMirrorStore.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/config/ContentContextWiringTest.java:56` return org.mockito.Mockito.mock(org.jooq.DSLContext.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/config/ContentContextWiringTest.java:61` return org.mockito.Mockito.mock(SearchMirrorStore.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/config/V2EventConsumerConfigurationTest.java:4` import static org.mockito.Mockito.mock;
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/config/V2EventConsumerConfigurationTest.java:98` InboxConsumerTemplate template = new InboxConsumerTemplate(mock(InboxRepository.class),
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/config/V2EventConsumerConfigurationTest.java:99` mock(DeadLetterRepository.class), TimeProvider.system(), 5, EventBusMetrics.noop());
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/AccessPolicyChangeHandlerTest.java:22` import static org.mockito.Mockito.mock;
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/AccessPolicyChangeHandlerTest.java:39` contents = mock(ContentApplicationService.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/AdminSecurityAlertNotifierTest.java:8` import static org.mockito.Mockito.mock;
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/AdminSecurityAlertNotifierTest.java:45` NotificationApplicationService notifications = mock(NotificationApplicationService.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/AdminSecurityAlertNotifierTest.java:46` TenantMembershipRepository memberships = mock(TenantMembershipRepository.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/AdminSecurityAlertNotifierTest.java:71` NotificationApplicationService notifications = mock(NotificationApplicationService.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/AdminSecurityAlertNotifierTest.java:72` TenantMembershipRepository memberships = mock(TenantMembershipRepository.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/AiRecoveryDispatcherTest.java:8` import static org.mockito.Mockito.mock;
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/AiRecoveryDispatcherTest.java:25` AiApplicationService service = mock(AiApplicationService.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/AiRecoveryDispatcherTest.java:40` AiApplicationService service = mock(AiApplicationService.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/AiRecoveryDispatcherTest.java:52` AiApplicationService service = mock(AiApplicationService.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/AiRecoveryDispatcherTest.java:65` AiApplicationService service = mock(AiApplicationService.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/ErrandLocationSweepWorkerTest.java:25` import static org.mockito.Mockito.mock;
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/ErrandLocationSweepWorkerTest.java:42` ErrandLocationService service = new ErrandLocationService(mock(ErrandOrderRepository.class),
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/ErrandLocationSweepWorkerTest.java:43` locations, mock(IdempotentCommandRepository.class), TimeProvider.mutable(T0),
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/EventTransportWiringTest.java:45` return org.mockito.Mockito.mock(org.jooq.DSLContext.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/EventTransportWiringTest.java:79` .mock(org.springframework.amqp.rabbit.connection.ConnectionFactory.class)))
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/MediaReclaimWorkerTest.java:8` import static org.mockito.Mockito.mock;
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/MediaReclaimWorkerTest.java:53` media = mock(MediaObjectRepository.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/MediaReclaimWorkerTest.java:54` storage = mock(BlobStorageGateway.class);
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/MediaReclaimWorkerTest.java:55` service = new MediaApplicationService(media, storage, mock(VirusScanGateway.class),

