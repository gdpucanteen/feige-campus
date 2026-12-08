package com.feige.v2.web.rest.trade;

import com.feige.v2.commerce.application.SecondhandRestockSubscriptionService;
import com.feige.v2.commerce.application.SecondhandRestockSubscriptionService.State;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/secondhand/listings/{id}/restock-subscription")
public class V2SecondhandRestockSubscriptionController {
    private final SecondhandRestockSubscriptionService subscriptions;

    public V2SecondhandRestockSubscriptionController(SecondhandRestockSubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    @GetMapping
    public ResponseEntity<State> state(@PathVariable PublicId id, HttpServletRequest request) {
        return privateState(subscriptions.state(V2Requests.tenant(request), id));
    }

    @PutMapping
    public ResponseEntity<State> set(@PathVariable PublicId id, @Valid @RequestBody Update body,
                                    HttpServletRequest request) {
        return privateState(subscriptions.set(V2Requests.tenant(request), id, body.subscribed(),
                V2Requests.idempotencyKey(request)));
    }

    private static ResponseEntity<State> privateState(State state) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate()).body(state);
    }

    public record Update(@NotNull Boolean subscribed) {
    }
}
