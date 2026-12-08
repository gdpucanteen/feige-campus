package com.feige.v2.infrastructure.http;

import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/** Checks before forwarding each buffer batch to the JDK byte accumulator. */
final class LimitedResponseBody implements HttpResponse.BodySubscriber<byte[]> {
    private final HttpResponse.BodySubscriber<byte[]> body = HttpResponse.BodySubscribers.ofByteArray();
    private long remaining;
    private final boolean oversizedHeader;
    private Flow.Subscription subscription;

    LimitedResponseBody(int limit, long declaredLength) {
        remaining = limit;
        oversizedHeader = declaredLength > limit;
    }

    @Override public CompletionStage<byte[]> getBody() {
        return body.getBody();
    }

    @Override public void onSubscribe(Flow.Subscription subscription) {
        this.subscription = subscription;
        if (oversizedHeader) {
            reject();
        } else {
            body.onSubscribe(subscription);
        }
    }

    @Override public void onNext(List<ByteBuffer> buffers) {
        for (ByteBuffer buffer : buffers) {
            remaining -= buffer.remaining();
            if (remaining < 0) {
                reject();
                return;
            }
        }
        body.onNext(buffers);
    }

    private void reject() {
        subscription.cancel();
        body.onError(new HttpTransport.ResponseLimitExceeded());
    }

    @Override public void onComplete() {
        body.onComplete();
    }

    @Override public void onError(Throwable failure) {
        body.onError(failure);
    }
}
