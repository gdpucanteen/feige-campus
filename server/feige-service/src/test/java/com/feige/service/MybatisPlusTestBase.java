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
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.ErrandOrder.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.PayRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.ExchangeItem.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.ExchangeRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.Secondhand.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.ScoreRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.Content.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.ClockInActivity.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.ClockInRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.Vote.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.Admire.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.LotteryActivity.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.LotteryPrize.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.LotteryParticipant.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.User.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.Comment.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.Focus.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.Inform.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.BlockRecord.class);
            TableInfoHelper.initTableInfo(assistant, com.feige.service.entity.Chat.class);

            initialized = true;
        }
    }
}
