package com.feige.v2.social.config;

import java.util.Objects;

import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.application.CommentApplicationService;
import com.feige.v2.social.application.DirectMessageApplicationService;
import com.feige.v2.social.application.FavoriteApplicationService;
import com.feige.v2.social.application.FollowApplicationService;
import com.feige.v2.social.application.NotificationApplicationService;
import com.feige.v2.social.application.ProfilePrivacyApplicationService;
import com.feige.v2.social.application.ReactionApplicationService;
import com.feige.v2.social.application.ReportApplicationService;
import com.feige.v2.social.application.ReportOutcomeQuery;
import com.feige.v2.social.application.UserBlockApplicationService;
import com.feige.v2.social.application.UserRestrictApplicationService;
import com.feige.v2.social.port.CommentMediaPort;
import com.feige.v2.social.port.CommentRepository;
import com.feige.v2.social.port.ContentAccessQueryPort;
import com.feige.v2.social.port.ContentModerationPort;
import com.feige.v2.social.port.ContentSummaryQueryPort;
import com.feige.v2.social.port.ConversationParticipantPrefRepository;
import com.feige.v2.social.port.ConversationRepository;
import com.feige.v2.social.port.DirectMessageRepository;
import com.feige.v2.social.port.DirectMessageReportAccessPort;
import com.feige.v2.social.port.DomainEventPublisher;
import com.feige.v2.social.port.FavoriteRepository;
import com.feige.v2.social.port.FollowRepository;
import com.feige.v2.social.port.IdempotentCommandRepository;
import com.feige.v2.social.port.IdempotentNotificationRepository;
import com.feige.v2.social.port.ProfilePrivacySettingsPort;
import com.feige.v2.social.port.ReactionRepository;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import com.feige.v2.social.port.ReportRepository;
import com.feige.v2.social.port.SecondhandListingVisibilityPort;
import com.feige.v2.social.port.SocialActorQueryPort;
import com.feige.v2.social.port.UserProfilePrivacyPort;

/**
 * 社交上下文的组装根。
 *
 * <p>与 {@code com.feige.v2.identity.config.IdentityConfiguration} 同一口径：这里刻意不出现
 * 任何 Spring 注解——{@code feige-social} 的编译期依赖只有 kernel 与 contracts，一旦在本模块
 * 写 {@code @Service/@Bean}，ArchUnit 门禁与 pom 都会立刻失败。交付层（feige-bootstrap）用
 * {@code @Bean + 本类} 把端口实现注入即可；组装顺序与服务间互持关系收敛在这一处，
 * 使"接线"在纯单测里就能被跑起来（见 test 里 SocialFixtures 的内存组装）。
 *
 * <p>八个应用服务存在互持（评论/反应/关注/私信都要借通知服务发"对方有新动态"，举报折叠要
 * 收口评论展示，收藏夹搬移条目要调反应服务，私信要按收件人的隐私设置判准入），因此
 * <b>只允许 compose 一次</b>再从
 * {@link SocialServices} 逐个取用——各处分别 new 会得到互不相干的服务实例，它们各自握着
 * 同一批仓储却互不共享状态，行为差别要等并发时才会暴露。
 *
 * @param settings 运行参数供给器（论坛 B5 二期热更）：每次 {@code get()} 都取当前生效值
 *                 （生产装配接 ForumSettingsService 的缓存读，admin 保存即失效重读），
 *                 不再是启动时冻结的快照。
 */
public record SocialConfiguration(java.util.function.Supplier<SocialOperationSettings> settings) {

    public SocialConfiguration {
        Objects.requireNonNull(settings, "settings");
    }

    /** 生产默认值：分页 20/10、评论上限 1000 码点、举报折叠阈值 5、私信撤回窗口 2 分钟、通知保留 90 天。 */
    public static SocialConfiguration defaults() {
        return new SocialConfiguration(SocialOperationSettings::productionDefaults);
    }

    /**
     * @param unitOfWork 多步写（评论+父计数+通知镜像、消息+会话位点+实时+事件）的工作单元；
     *                   生产装配必须给 JooqUnitOfWork，内存测试台给 passthrough。
     */
    public SocialServices compose(PortBundle ports, UnitOfWork unitOfWork) {
        Objects.requireNonNull(ports, "ports");
        Objects.requireNonNull(unitOfWork, "unitOfWork");
        // 组装顺序即依赖顺序：通知先行（其余四类动作都要借它发通知），评论先于反应与举报
        // （反应按评论存在性校验，举报折叠后要收口评论展示），反应先于收藏（条目登记复用反应事实）。
        NotificationApplicationService notifications = new NotificationApplicationService(ports.notifications(),
                ports.contentAccess(), ports.contentSummaries(), ports.realtime(), ports.events(),
                ports.muteQuery(), settings, ports.time());
        // 举报结论回读（PMX-P1-12）：通知列表渲染时要按事件键把成立/驳回与裁决理由从举报行读回来。
        // 走装配后注入而不是构造参数，是为了不给通知服务加上"必须有举报上下文"的硬前提
        // （未接线时它退回历史口径「系统通知」，而不是整个通知链起不来）；共用同一个举报仓储实例，
        // 端口只暴露读（ReportOutcomeQueryPort），渲染侧拿不到写能力。
        notifications.setReportOutcomes(new ReportOutcomeQuery(ports.reports()));
        // 拉黑（V55）：评论面守卫（P2-10）与私信守卫共用同一实例——先于 commentService 组装。
        UserBlockApplicationService userBlocks = new UserBlockApplicationService(ports.userBlocks(),
                ports.actors(), ports.time());
        CommentApplicationService comments = new CommentApplicationService(ports.comments(), ports.contentAccess(),
                ports.actors(), ports.idempotency(), notifications, ports.commentMedia(), settings, ports.time(),
                unitOfWork, userBlocks);
        comments.setMentionFollows(ports.follows());
        ReactionApplicationService reactions = new ReactionApplicationService(ports.reactions(), ports.comments(),
                ports.contentAccess(), ports.actors(), ports.listingVisibility(), notifications,
                ports.time(), unitOfWork);
        FavoriteApplicationService favorites = new FavoriteApplicationService(ports.favorites(),
                ports.reactions(), ports.comments(), ports.contentAccess(), ports.contentSummaries(),
                ports.listingVisibility(), reactions, settings, ports.time(), unitOfWork);
        ReportApplicationService reports = new ReportApplicationService(ports.reports(), ports.comments(), comments,
                ports.contentAccess(), ports.moderation(), ports.actors(), notifications, settings, ports.time(),
                unitOfWork, ports.listingVisibility(), ports.directMessageReportAccess());
        FollowApplicationService follows = new FollowApplicationService(ports.follows(), ports.privacy(),
                ports.profilePrivacy(), ports.actors(), notifications, ports.time(), unitOfWork);
        // 隐私设置必须在私信之前组装：会话创建的唯一入口要用收件人的准入策略判放行，
        // 一个只有读写、没有执行点的设置等于把"不接受私信"写成客户端可改的展示文案。
        ProfilePrivacyApplicationService privacySettings = new ProfilePrivacyApplicationService(
                ports.profilePrivacy(), ports.follows());
        // 拉黑（V55）在私信之前组装：发送链开头做双向静默守卫（任何写之前拒绝）；
        // 实例已在其守卫面（评论面 P2-10 + 私信面）共用，此处不再重复构造
        UserRestrictApplicationService userRestricts = new UserRestrictApplicationService(ports.userRestricts(),
                ports.actors(), ports.time());
        DirectMessageApplicationService messages = new DirectMessageApplicationService(ports.conversations(),
                ports.messages(), ports.contentAccess(), ports.contentSummaries(), ports.realtime(), ports.actors(),
                notifications, ports.events(), settings, ports.time(), privacySettings, userBlocks,
                userRestricts, ports.follows(), ports.prefs(), unitOfWork);
        reports.setDirectMessageReportAuthorizer(messages::requireReportableMessage);
        return new SocialServices(notifications, comments, reactions, favorites, reports, follows, messages,
                privacySettings, userBlocks, userRestricts);
    }

    /** 端口清单：由基础设施层提供实现。 */
    public record PortBundle(IdempotentNotificationRepository notifications,
                             CommentRepository comments,
                             ReactionRepository reactions,
                             FavoriteRepository favorites,
                             ReportRepository reports,
                             FollowRepository follows,
                             ConversationRepository conversations,
                             ConversationParticipantPrefRepository prefs,
                             DirectMessageRepository messages,
                             ContentAccessQueryPort contentAccess,
                             ContentSummaryQueryPort contentSummaries,
                             ContentModerationPort moderation,
                             SocialActorQueryPort actors,
                             UserProfilePrivacyPort privacy,
                             ProfilePrivacySettingsPort profilePrivacy,
                             com.feige.v2.social.port.UserBlockRepository userBlocks,
                             com.feige.v2.social.port.UserRestrictRepository userRestricts,
                             IdempotentCommandRepository idempotency,
                             RealtimeDeliveryPort realtime,
                             com.feige.v2.social.port.DomainEventPublisher events,
                             com.feige.v2.social.port.NotificationMuteQueryPort muteQuery,
                             SecondhandListingVisibilityPort listingVisibility,
                             DirectMessageReportAccessPort directMessageReportAccess,
                             CommentMediaPort commentMedia,
                             TimeProvider time) {

        public PortBundle {
            Objects.requireNonNull(notifications, "notifications");
            Objects.requireNonNull(comments, "comments");
            Objects.requireNonNull(reactions, "reactions");
            Objects.requireNonNull(favorites, "favorites");
            Objects.requireNonNull(reports, "reports");
            Objects.requireNonNull(follows, "follows");
            Objects.requireNonNull(conversations, "conversations");
            Objects.requireNonNull(prefs, "prefs");
            Objects.requireNonNull(messages, "messages");
            Objects.requireNonNull(contentAccess, "contentAccess");
            Objects.requireNonNull(contentSummaries, "contentSummaries");
            Objects.requireNonNull(moderation, "moderation");
            Objects.requireNonNull(actors, "actors");
            Objects.requireNonNull(privacy, "privacy");
            Objects.requireNonNull(profilePrivacy, "profilePrivacy");
            Objects.requireNonNull(userBlocks, "userBlocks");
            Objects.requireNonNull(userRestricts, "userRestricts");
            Objects.requireNonNull(idempotency, "idempotency");
            Objects.requireNonNull(realtime, "realtime");
            Objects.requireNonNull(events, "events");
            Objects.requireNonNull(listingVisibility, "listingVisibility");
            Objects.requireNonNull(directMessageReportAccess, "directMessageReportAccess");
            Objects.requireNonNull(commentMedia, "commentMedia");
            Objects.requireNonNull(time, "time");
        }
    }

    /** 九个用例入口：交付层只允许依赖本记录，不得自行 new 应用服务。 */
    public record SocialServices(NotificationApplicationService notifications,
                                 CommentApplicationService comments,
                                 ReactionApplicationService reactions,
                                 FavoriteApplicationService favorites,
                                 ReportApplicationService reports,
                                 FollowApplicationService follows,
                                 DirectMessageApplicationService messages,
                                 ProfilePrivacyApplicationService profilePrivacy,
                                 UserBlockApplicationService userBlocks,
                                 UserRestrictApplicationService userRestricts) {

        public SocialServices {
            Objects.requireNonNull(notifications, "notifications");
            Objects.requireNonNull(comments, "comments");
            Objects.requireNonNull(reactions, "reactions");
            Objects.requireNonNull(favorites, "favorites");
            Objects.requireNonNull(reports, "reports");
            Objects.requireNonNull(follows, "follows");
            Objects.requireNonNull(messages, "messages");
            Objects.requireNonNull(profilePrivacy, "profilePrivacy");
            Objects.requireNonNull(userBlocks, "userBlocks");
            Objects.requireNonNull(userRestricts, "userRestricts");
        }
    }
}
