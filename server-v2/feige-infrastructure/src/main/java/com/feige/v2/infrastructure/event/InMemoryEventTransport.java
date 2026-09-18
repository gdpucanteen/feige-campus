package com.feige.v2.infrastructure.event;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.platform.port.EventTransport;

/**
 * 内存事件传输：{@link #send} 不经过任何 broker，方法正常返回即视为"已投递"。
 *
 * <p><b>只适用于本地开发与单机部署。</b>它给出的投递语义是"进程内火并忘"：事件没有真正的下家，
 * 重启即丢，多副本部署下每个副本只会看见自己发的事件——这些在单机联调里都可接受，
 * 在生产上等于静默关闭事件驱动。多副本或需要事件可重放的环境必须配
 * {@code feige.v2.events.transport: rabbit}（{@code RabbitEventPublisher}）。
 *
 * <p>环形缓冲只保留最近 N 条投递记录（进程内诊断用），总量计数用 {@link AtomicLong}：
 * Outbox 洪峰不能把堆打爆，也不能为了记录诊断信息拖慢投递路径。线程安全：
 * {@code OutboxDispatcher} 的调度线程与测试的并发压测线程可能同时调用 {@link #send}。
 */
public final class InMemoryEventTransport implements EventTransport {

    /** 一条已投递事件的诊断快照。 */
    public record Delivery(String queueName, String eventId, String eventType, Instant at) {
    }

    private final int recentCapacity;
    private final Deque<Delivery> recent = new ArrayDeque<>();
    private final AtomicLong delivered = new AtomicLong();

    public InMemoryEventTransport() {
        this(1024);
    }

    public InMemoryEventTransport(int recentCapacity) {
        if (recentCapacity < 1) {
            throw new IllegalArgumentException("环形缓冲容量必须 >= 1");
        }
        this.recentCapacity = recentCapacity;
    }

    @Override
    public void send(String queueName, DomainEventEnvelope<?> envelope) {
        Objects.requireNonNull(queueName, "queueName");
        Objects.requireNonNull(envelope, "envelope");
        delivered.incrementAndGet();
        synchronized (recent) {
            if (recent.size() == recentCapacity) {
                recent.pollFirst();
            }
            recent.addLast(new Delivery(queueName, envelope.eventId(), envelope.eventType(), Instant.now()));
        }
    }

    /** 累计投递条数：启动后诊断"内存档是不是真的在发"只看这一个数。 */
    public long deliveredCount() {
        return delivered.get();
    }

    /** 最近投递快照（时间正序，最多 {@code recentCapacity} 条）；与计数器一致地反映并发写入。 */
    public List<Delivery> recentDeliveries() {
        synchronized (recent) {
            return new ArrayList<>(recent);
        }
    }
}
