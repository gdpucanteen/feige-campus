package com.feige.v2.content.config;

import java.util.Objects;

import com.feige.v2.content.application.ContentAccessPolicy;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentCacheKeyFactory;
import com.feige.v2.content.application.ContentOutletService;
import com.feige.v2.content.domain.AccessPolicyEngine;
import com.feige.v2.content.port.AccessPolicyRepository;
import com.feige.v2.content.port.AuthorQueryPort;
import com.feige.v2.content.port.CommentThreadQueryPort;
import com.feige.v2.content.port.ContentCachePort;
import com.feige.v2.content.port.ContentFactRepository;
import com.feige.v2.content.port.ContentRepository;
import com.feige.v2.content.port.DomainEventPublisher;
import com.feige.v2.content.port.IdempotentCommandRepository;
import com.feige.v2.content.port.MediaAccessPort;
import com.feige.v2.content.port.NotificationMirrorPort;
import com.feige.v2.content.port.SearchIndexPort;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 内容上下文的组装根（compose）。
 *
 * <p>与 {@link ContentPolicyConfiguration} 的分工：那边是<b>可调参数</b>的单一真相
 * （页大小/TTL/摘要长度，自带校验），这边只负责"端口 → 应用服务"的构造顺序——
 * 不重复任何参数定义，也不出现第二个 {@code productionDefaults}。
 *
 * <p>本类刻意不出现任何 Spring 注解：{@code feige-content} 的编译期依赖只有 kernel 与 contracts，
 * 一旦出现 {@code @Service/@Bean}，ArchUnit 门禁与 pom 都会立刻失败。
 * 交付层（feige-bootstrap）用 {@code @Bean} 把端口实现递给 {@link #compose} 即可，
 * 构造顺序与共享实例约束留在这里，使"接线"在纯单测里就能跑起来
 * （见 feige-content 测试里的 {@code ContentFixtures.World}，与本类同一构造顺序）。
 *
 * <p>关键不变量：{@link ContentAccessPolicy} 与 {@link ContentCacheKeyFactory} 只 new 一次，
 * {@link ContentApplicationService} 与 {@link ContentOutletService} 必须<b>共享同一份</b>——
 * 写侧"发布完自己回读"要经同一把策略闸门与同一套缓存 key；分开各 compose 一次会得到
 * 两把互不相干的闸门，读侧绕过写侧失效逻辑的窗口只有并发时才暴露。
 */
public final class ContentConfiguration {

    private ContentConfiguration() {
    }

    /**
     * 唯一的组装入口。
     *
     * @param settings 运行参数供给器（B5 二期热更语义）：每次 {@code get()} 取当前生效值，
     *                 生产装配接论坛设置中心缓存读，admin 保存即生效
     * @param ports    端口清单（由基础设施层提供实现）
     */
    public static ContentServices compose(java.util.function.Supplier<ContentPolicyConfiguration> settings,
                                          PortBundle ports,
                                          UnitOfWork unitOfWork) {
        return compose(settings, ports, unitOfWork, V2Metrics.noop());
    }

    public static ContentServices compose(java.util.function.Supplier<ContentPolicyConfiguration> settings,
                                          PortBundle ports,
                                          UnitOfWork unitOfWork, V2Metrics metrics) {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(ports, "ports");
        ContentCacheKeyFactory keys = new ContentCacheKeyFactory();
        ContentAccessPolicy access = new ContentAccessPolicy(ports.policies(), ports.authors(),
                new AccessPolicyEngine(), ports.time());
        access.setMetrics(metrics);
        ContentOutletService outlets = new ContentOutletService(ports.contents(), access, keys, ports.cache(),
                ports.commentThreads(), ports.media(), ports.searchIndex(), ports.facts(),
                ports.authors(), settings, ports.time(), metrics);
        ContentApplicationService contents = new ContentApplicationService(ports.contents(), ports.authors(),
                ports.media(), ports.idempotency(), ports.events(), ports.notifications(),
                ports.policies(), access, keys, ports.cache(), outlets, settings, ports.time(), unitOfWork);
        contents.setMetrics(metrics);
        return new ContentServices(contents, outlets, access, keys);
    }

    /** 端口清单：由基础设施层提供实现；{@code time} 与端口并列，因为它是 kernel 原语而非端口。 */
    public record PortBundle(ContentRepository contents,
                             ContentFactRepository facts,
                             AccessPolicyRepository policies,
                             AuthorQueryPort authors,
                             CommentThreadQueryPort commentThreads,
                             IdempotentCommandRepository idempotency,
                             NotificationMirrorPort notifications,
                             ContentCachePort cache,
                             SearchIndexPort searchIndex,
                             MediaAccessPort media,
                             DomainEventPublisher events,
                             TimeProvider time) {

        public PortBundle {
            Objects.requireNonNull(contents, "contents");
            Objects.requireNonNull(facts, "facts");
            Objects.requireNonNull(policies, "policies");
            Objects.requireNonNull(authors, "authors");
            Objects.requireNonNull(commentThreads, "commentThreads");
            Objects.requireNonNull(idempotency, "idempotency");
            Objects.requireNonNull(notifications, "notifications");
            Objects.requireNonNull(cache, "cache");
            Objects.requireNonNull(searchIndex, "searchIndex");
            Objects.requireNonNull(media, "media");
            Objects.requireNonNull(events, "events");
            Objects.requireNonNull(time, "time");
        }
    }

    /** 用例入口：交付层只允许依赖本记录，不得自行 new 应用服务或 ContentAccessPolicy。 */
    public record ContentServices(ContentApplicationService contents,
                                  ContentOutletService outlets,
                                  ContentAccessPolicy access,
                                  ContentCacheKeyFactory keys) {

        public ContentServices {
            Objects.requireNonNull(contents, "contents");
            Objects.requireNonNull(outlets, "outlets");
            Objects.requireNonNull(access, "access");
            Objects.requireNonNull(keys, "keys");
        }
    }
}
