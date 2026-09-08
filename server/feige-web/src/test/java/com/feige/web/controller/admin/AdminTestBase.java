package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;

/**
 * Admin Controller 测试基类 — 初始化 MyBatis-Plus 实体 lambda 缓存
 *
 * 问题：纯 Mockito 单元测试中，LambdaUpdateWrapper.set(Entity::getField, value)
 * 需要 MyBatis-Plus 的 TableInfo 缓存，但测试环境没有 Spring/MyBatis 上下文。
 *
 * 解决方案：在 @BeforeAll 中手动初始化所有需要的实体 TableInfo。
 *
 * 注意：不使用 @TestInstance(PER_CLASS)，因为会导致 Mockito @Mock 字段在测试方法间
 * 被重用而不重置，从而导致 stub 泄漏和测试间状态污染。
 */
public abstract class AdminTestBase {

    private static volatile boolean initialized = false;

    @BeforeAll
    static void initMybatisPlus() {
        if (initialized) return;
        synchronized (AdminTestBase.class) {
            if (initialized) return;

            MybatisConfiguration configuration = new MybatisConfiguration();
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");

            // 初始化 Admin Controller 测试中用到的所有实体类
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.errand.entity.ErrandOrder.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.LotteryActivity.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.Reward.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.User.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.School.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.BlockRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.trade.entity.Secondhand.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.Comment.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.content.entity.SensitiveWord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.Badge.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.user.entity.Vip.class);
            // 管理端新增接口相关实体 — 任务订单/组局/积分/邀请码抽奖/七日情侣/AI Token
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.errand.entity.TaskOrder.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.Party.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.ScoreRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.InviteCodeLottery.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.InviteCodeParticipant.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.social.entity.SevenDayCouple.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.domain.ai.entity.AIToken.class);

            initialized = true;
        }
    }
}
