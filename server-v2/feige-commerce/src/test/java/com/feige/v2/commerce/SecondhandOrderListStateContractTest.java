package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.feige.v2.commerce.port.SecondhandOrderRepository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 二手订单列表筛选词表的第二道闸：契约 {@code SecondhandOrderListState} 必须与
 * {@link SecondhandOrderRepository.ListState} 逐字、逐序相等。
 *
 * <p>为什么单独立一条：契约那一格自称"服务端 SecondhandOrderRepository.ListState，逐字同序"，
 * 但它是<b>客户端路由</b>（{@code GET /api/v2/secondhand/orders#state}）——既不在
 * {@code AdminStateContractVocabularyTest} 的管理端登记表里，也不被 {@code check-contract-sync}
 * F 段的派生判据（只扫 {@code /^Admin.*State$/}）扫到。于是两边的顺序在无人看守处漂了：
 * 契约把 REFUND_REQUESTED/REFUNDED 排在 COMPLETED 之前，服务端是生命周期序
 * （COMPLETED 在退款两态之前）。本类把这一格钉住，<b>顺序也钉</b>——顺序就是筛选下拉的显示顺序，
 * 与 {@code AdminStateContractVocabularyTest} 对管理端那几枚的判据同一口径。
 *
 * <p>读不到文件、解析不到枚举块都<b>直接失败</b>：一个"读不到就当通过"的契约核对比没核对更坏。
 */
@DisplayName("二手订单列表筛选词表：契约枚举 == SecondhandOrderRepository.ListState（逐字且逐序）")
class SecondhandOrderListStateContractTest {

    @Test
    @DisplayName("契约 SecondhandOrderListState 与服务端 ListState 逐字逐序相等")
    void contractEnumMatchesRepositoryEnum() throws Exception {
        Path contract = Path.of("..", "..", "packages", "api-contract", "openapi.yaml")
                .toAbsolutePath().normalize();
        assertThat(contract).as("对账的输入是这份契约，读不到就是门禁丢了输入，不许当成通过").exists();

        List<String> declared = enumValuesOf(Files.readAllLines(contract), "SecondhandOrderListState");
        assertThat(declared)
                .as("契约里没有 SecondhandOrderListState 枚举块（判据本身要能失败）")
                .isNotEmpty();

        List<String> server = new ArrayList<>();
        for (SecondhandOrderRepository.ListState state : SecondhandOrderRepository.ListState.values()) {
            server.add(state.name());
        }
        assertThat(declared)
                .as("筛选词表 ⇄ 服务端 ListState：逐字且逐序（改顺序就是改下拉显示顺序）")
                .containsExactlyElementsOf(server);
    }

    /** 在契约里找 {@code <name>:} 块下的 {@code enum: [A, B]} 行，按声明顺序返回取值。 */
    private static List<String> enumValuesOf(List<String> lines, String schemaName) {
        String header = "    " + schemaName + ":";
        for (int index = 0; index < lines.size(); index++) {
            if (!lines.get(index).equals(header)) {
                continue;
            }
            for (int cursor = index + 1; cursor < lines.size(); cursor++) {
                String line = lines.get(cursor);
                // 恰好 4 空格开头 = 下一个 schema，当前块到此为止
                if (line.startsWith("    ") && !line.startsWith("     ")) {
                    break;
                }
                Matcher enumLine = Pattern.compile("^\\s*enum:\\s*\\[([^\\]]*)\\]\\s*$").matcher(line);
                if (enumLine.find()) {
                    List<String> values = new ArrayList<>();
                    for (String token : enumLine.group(1).split(",")) {
                        if (!token.isBlank()) {
                            values.add(token.trim());
                        }
                    }
                    return values;
                }
            }
        }
        return List.of();
    }
}
