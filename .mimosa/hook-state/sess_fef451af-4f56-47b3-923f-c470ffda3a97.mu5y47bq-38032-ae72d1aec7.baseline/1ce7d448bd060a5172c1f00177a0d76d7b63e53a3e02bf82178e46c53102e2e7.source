package com.feige.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;

/**
 * MyBatis-Plus 测试基类 — 初始化实体 lambda 缓存
 *
 * <p>问题：纯 Mockito 单元测试中，LambdaUpdateWrapper.set(Entity::getField, value)
 * 需要 MyBatis-Plus 的 TableInfo 缓存，但测试环境没有 Spring/MyBatis 上下文。
 *
 * <p>解决方案：在 @BeforeAll 中手动初始化所有实体的 TableInfo。
 *
 * <p>使用方式：让测试类继承此基类即可。
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class MybatisPlusTestBase {

    private static boolean initialized = false;

    @BeforeAll
    void initMybatisPlus() {
        if (initialized) return;
        synchronized (MybatisPlusTestBase.class) {
            if (initialized) return;

            MybatisConfiguration configuration = new MybatisConfiguration();
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");

            // 初始化所有需要的实体类
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.errand.entity.ErrandOrder.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.errand.entity.ErrandRating.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.payment.entity.PayRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.trade.entity.ExchangeItem.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.trade.entity.ExchangeRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.trade.entity.Secondhand.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.ScoreRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.Content.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.ClockInActivity.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.ClockInRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.Vote.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.Admire.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.LotteryActivity.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.LotteryPrize.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.LotteryParticipant.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.User.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.Comment.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.Focus.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.Inform.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.BlockRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.Chat.class);
            // 新增实体 — 为补充单元测试初始化TableInfo缓存
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.Vip.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.errand.entity.ErrandRider.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.errand.entity.RiderBalanceRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.Plate.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.BbsConfig.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.rating.entity.RatingCategory.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.rating.entity.RatingObject.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.UserRating.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.rating.entity.RatingLike.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.SignUpActivity.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.SignUpInfo.class);
            // 补充实体 — 为覆盖率提升测试初始化TableInfo缓存
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.School.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.LoginRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.operation.entity.Remind.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.CheckRecord.class);
            // 补充实体 — 第二批覆盖率提升测试
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.UserSchool.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.HotPostLibrary.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.HotPostUser.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.course.entity.CourseTable.class);
            // 补充实体 — 第三批覆盖率提升测试(SocialFeature)
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.SevenDayPerson.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.SevenDayCouple.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.SevenDaySquare.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.InviteCodeLottery.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.InviteCodeParticipant.class);
            // P4 补充实体 — T4.2 SecondHandChat
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.trade.entity.SecondHandChat.class);
            // P0(PM-二手) 补充实体 — 收藏/浏览历史落库
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.trade.entity.SecondhandFavorite.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.trade.entity.SecondhandViewHistory.class);
            // P1 补充实体 — T1.5/T1.3 用户钱包 + 补偿表
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.payment.entity.UserWallet.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.payment.entity.UserWalletRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.payment.entity.PaymentCompensation.class);
            // P5 补充实体 — 覆盖率提升测试(Announcement + PageTemplate)
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.operation.entity.Announcement.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.operation.entity.PageTemplate.class);
            // V42 云端模板库（pm-editor P1-6）
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.operation.entity.PageBuilderTemplate.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.operation.entity.PopupNoRemind.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.Reward.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.ActivityOwner.class);
            // 补充实体 — 第四批覆盖率提升测试(Party/Reward/TaskOrder/UserWallet/Sign/InfoCard/PayConfig/PayRecord等)
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.Party.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.PartyJoin.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.PartyKind.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.errand.entity.TaskOrder.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.errand.entity.TaskOrderApplicant.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.Sign.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.InfoCard.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.payment.entity.PayConfig.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.payment.entity.PayRecord.class);
            // 补充实体 — 第五批覆盖率提升测试(AIToken/ExamineQuestion/PaymentCompensation/SubscriptionLog等)
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.ai.entity.AIToken.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.ai.entity.ExamineQuestion.class);
            // P2/P3 补充实体 — 成长体系/勋章/话题
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.UserLevel.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.Badge.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.UserBadge.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.Topic.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.TopicSubscribe.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.operation.entity.Advertisement.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.operation.entity.OperationRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.operation.entity.Feedback.class);
            // V52 DIMC-01/DIMC-04 — 评论点赞/投票明细事实源实体
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.CommentLike.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.VoteResult.class);

            initialized = true;
        }
    }
}
