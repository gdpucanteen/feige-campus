package com.feige.v2.social.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.social.SocialFixtures;
import com.feige.v2.social.port.SensitiveWordScanPort;

/**
 * 私信敏感词扫描（R-82，修复 deepdive/16 新发现E2-1）：此前 {@code SensitiveWordPort}
 * 只装配进内容发布链（{@code ContentApplicationService#scanForPublish}），私信发送链零扫描——
 * 违规私信只能事后举报发现。本测试把词表端口接进发送链后的三种形状钉死：
 * <ol>
 *   <li><b>命中即拒</b>：正文含词表词 → 拒绝落库投递，与内容链"绝不静默放行"同向
 *       （私信没有人工审核队列，"转人工"等于不送达=假成功）；</li>
 *   <li><b>未命中标行</b>：正常消息照常发送，不因接线口而误伤；</li>
 *   <li><b>端口未装配 fail-open</b>：{@code null} 端口跳过扫描、不阻断发送——与内容链
 *       {@code words == null → 跳过本地扫描} 同语义，未配置词表的学校不丧失发送能力。</li>
 * </ol>
 */
@DisplayName("私信敏感词扫描：命中即拒、未命中标行、端口未装配 fail-open")
class DirectMessageSensitiveWordTest {

    private final SocialFixtures.World world = new SocialFixtures.World();

    /** 与 content 链 {@code firstHit} 同语义的内存词表：逐词 contains（忽略大小写）。 */
    private static FakeWordList wordList(String... words) {
        return new FakeWordList(List.of(words));
    }

    static final class FakeWordList implements SensitiveWordScanPort {

        private final List<String> words;

        FakeWordList(List<String> words) {
            this.words = List.copyOf(words);
        }

        @Override
        public Optional<String> firstHit(long tenantId, String text) {
            if (text == null || text.isBlank()) {
                return Optional.empty();
            }
            return words.stream()
                    .filter(word -> text.toLowerCase().contains(word.toLowerCase()))
                    .findFirst();
        }
    }

    @Test
    @DisplayName("命中敏感词：发送被拒（DM_SENSITIVE_WORD_REJECTED），不落库不投递，且不回显命中的词")
    void hitRejectsAndPersistsNothing() {
        world.messageService.setSensitiveWordScanPort(wordList("违禁词"));
        int before = world.messages.size();

        assertThatThrownBy(() -> world.messageService.send(world.sender("dm-r82-hit"),
                SocialFixtures.DM_RECEIVER, "这句话包含违禁词内容", null))
                .isInstanceOf(V2Exception.class)
                // 不回显命中的词（IM 打磨 2026-10-24 P1-5）：错误文案带词 = 把词表逐字回给探测方
                .hasMessageNotContaining("违禁词")
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.DM_SENSITIVE_WORD_REJECTED);

        assertThat(world.messages.size()).as("拒绝后不得留下消息行").isEqualTo(before);
    }

    @Test
    @DisplayName("未命中：正常消息照常发送，不因接线口误伤合法内容")
    void cleanMessageStillDelivers() {
        world.messageService.setSensitiveWordScanPort(wordList("违禁词"));

        var sent = world.messageService.send(world.sender("dm-r82-clean"),
                SocialFixtures.DM_RECEIVER, "今晚食堂吃什么", null);

        assertThat(sent.messageId()).as("未命中的消息必须落库成功").isNotNull();
        assertThat(world.messages.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("端口未装配（fail-open，与内容链同语义）：不阻断发送")
    void unwiredPortFailsOpen() {
        // World 默认不接敏感词端口——修复前发送链也是这个形状。
        var sent = world.messageService.send(world.sender("dm-r82-unwired"),
                SocialFixtures.DM_RECEIVER, "没有接词表端口，照常发", null);

        assertThat(sent.messageId()).isNotNull();
    }
}
