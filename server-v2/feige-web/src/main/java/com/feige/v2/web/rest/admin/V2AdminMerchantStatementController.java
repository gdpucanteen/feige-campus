package com.feige.v2.web.rest.admin;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.application.MerchantStatementCalendar;
import com.feige.v2.money.application.MerchantStatementCalendar.Policy;
import com.feige.v2.money.application.MerchantStatementCalendar.Route;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/admin/funds/merchant-statements")
public final class V2AdminMerchantStatementController {
    private final MerchantStatementCalendar calendar;

    public V2AdminMerchantStatementController(MerchantStatementCalendar calendar) {
        this.calendar = calendar;
    }

    @GetMapping
    public RouteList listMerchantStatementRoutes(HttpServletRequest request) {
        var actor = V2AdminRequests.moneyOperator(request);
        return new RouteList(calendar.routes(actor.tenantId()).stream().map(RouteView::of).toList());
    }

    @GetMapping("/{channel}")
    public DayList listMerchantStatementDays(@PathVariable PaymentChannel channel,
            @RequestParam LocalDate from, @RequestParam LocalDate to, HttpServletRequest request) {
        return new DayList(calendar.days(V2AdminRequests.moneyOperator(request).tenantId(), channel, from, to)
                .stream().map(DayView::of).toList());
    }

    @PutMapping("/{channel}/policy")
    public RouteView saveMerchantStatementPolicy(@PathVariable PaymentChannel channel,
            @Valid @RequestBody PolicyRequest body, HttpServletRequest request) {
        var actor = V2AdminRequests.moneyOperator(request);
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("保存账单日历需提供幂等键");
        }
        try {
            var policy = new Policy(body.expectedVersion(), body.enabled(), ZoneId.of(body.zone()),
                    LocalTime.ofSecondOfDay(body.releaseMinute() * 60L), body.lookbackDays(), body.retryMinutes(),
                    body.missingAfterMinutes());
            return RouteView.of(calendar.save(actor.tenantId(), channel, policy, actor.actorId(), body.reason().strip()));
        } catch (DateTimeException invalid) {
            throw ErrorCode.VALIDATION_FAILED.of("账单时区或出账时刻无效");
        }
    }

    public record RouteList(List<RouteView> items) { }

    public record DayList(List<DayView> items) { }

    public record DayView(LocalDate date, java.time.Instant releaseAt, java.time.Instant missingAt, String state,
                          JobView job, int revisions) {
        static DayView of(MerchantStatementCalendar.Day day) {
            return new DayView(day.date(), day.releaseAt(), day.missingAt(),
                    AdminStateVocabulary.requireEmitted("AdminMerchantStatementDay.state", day.state().name()),
                    day.job() == null ? null : JobView.of(day.job()), day.revisions());
        }
    }

    public record JobView(String state, int attempts, java.time.Instant runAfter, java.time.Instant finishedAt) {
        static JobView of(MerchantStatementCalendar.Job job) {
            return new JobView(AdminStateVocabulary.requireEmitted("AdminMerchantStatementJob.state", job.state().name()),
                    job.attempts(), job.runAfter(), job.finishedAt());
        }
    }

    public record RouteView(String channel, String merchantLabel, boolean importAvailable, long version,
                            boolean enabled, String zone, int releaseMinute, int lookbackDays, int retryMinutes,
                            int missingAfterMinutes) {
        static RouteView of(Route route) {
            var policy = route.policy();
            return new RouteView(AdminStateVocabulary.requireEmitted("AdminMerchantStatementRoute.channel",
                    route.channel().name()), route.merchantLabel(), route.importAvailable(), policy.version(),
                    policy.enabled(), policy.zone().getId(), policy.releaseTime().toSecondOfDay() / 60, policy.lookbackDays(),
                    policy.retryMinutes(), policy.missingAfterMinutes());
        }
    }

    public record PolicyRequest(@NotNull @Min(0) Long expectedVersion, @NotNull Boolean enabled,
            @NotBlank @Size(max = 64) String zone, @NotNull @Min(0) @Max(1439) Integer releaseMinute,
            @NotNull @Min(1) @Max(MerchantStatementCalendar.MAX_DAYS) Integer lookbackDays,
            @NotNull @Min(0) @Max(MerchantStatementCalendar.MAX_MINUTES) Integer retryMinutes,
            @NotNull @Min(1) @Max(MerchantStatementCalendar.MAX_MINUTES) Integer missingAfterMinutes,
            @NotBlank @Size(max = 180) String reason) { }
}
