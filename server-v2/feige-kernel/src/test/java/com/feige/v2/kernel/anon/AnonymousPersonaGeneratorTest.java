package com.feige.v2.kernel.anon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

class AnonymousPersonaGeneratorTest {

    private static byte[] seedOf(int n) {
        // 用整数构造固定种子：测试内不允许随机源，保证失败可复现。
        // 逐字节散布 n 的不同位（含乘法搅动），风格位 seed[0] 随 n 奇偶翻转，两种风格都被覆盖
        byte[] seed = new byte[16];
        seed[0] = (byte) n;
        seed[1] = (byte) (n >>> 8);
        seed[2] = (byte) (n * 31 + 7);
        seed[3] = (byte) (n >>> 13);
        seed[4] = (byte) (n * 17 + 3);
        seed[5] = (byte) (n * 11 + 1);
        seed[6] = (byte) (n * 7 + 5);
        return seed;
    }

    @Test
    void avatarCatalogIsPinned() {
        // 头像 key 顺序进契约与两端素材文件名，锚定首尾防无意识重排
        assertThat(AnonymousPersonaCatalog.AVATARS).hasSize(16);
        assertThat(AnonymousPersonaCatalog.AVATARS.get(0)).isEqualTo("fox");
        assertThat(AnonymousPersonaCatalog.AVATARS.get(15)).isEqualTo("axolotl");
        assertThat(AnonymousPersonaCatalog.isKnownAvatar("panda")).isTrue();
        assertThat(AnonymousPersonaCatalog.isKnownAvatar("doggo")).isFalse();
        assertThat(AnonymousPersonaCatalog.isKnownAvatar(null)).isFalse();

        // 组合数护栏：扩充词池时此处有意失败，提醒同步组合数口径
        assertThat(AnonymousPersonaCatalog.combinationCount()).isEqualTo(32 * 32 + 32 * 32);
        // 词池首项锚点：现有项只能尾部追加（重排 = 存量匿名用户当场换脸）
        assertThat(AnonymousPersonaCatalog.ZH_MODIFIERS.get(0)).isEqualTo("秋天的");
        assertThat(AnonymousPersonaCatalog.ZH_SUBJECTS.get(0)).isEqualTo("木头");
        assertThat(AnonymousPersonaCatalog.FOREIGN_NAMES.get(0)).isEqualTo("杰克");
        assertThat(AnonymousPersonaCatalog.FOREIGN_TRAITS.get(0)).isEqualTo("戴墨镜的");
    }

    @Test
    void deriveIsDeterministicForSameSeedAndAttempt() {
        byte[] seed = seedOf(42);
        assertThat(AnonymousPersonaGenerator.derive(seed, 0))
                .isEqualTo(AnonymousPersonaGenerator.derive(seed, 0));
        assertThat(AnonymousPersonaGenerator.derive(seed, 3))
                .isEqualTo(AnonymousPersonaGenerator.derive(seed, 3));
    }

    @Test
    void aliasesStayInsideWordPoolsAndBothStylesOccur() {
        // 词池组合覆盖：派生别名必须命中且只命中一种词池形状
        //（主体词与外国名字集合不相交，两形状互斥）；
        // 头像只能是预设 key，record 校验兜底，这里显式断言防将来绕过
        boolean zhSeen = false;
        boolean foreignSeen = false;
        for (int i = 0; i < 1024; i++) {
            AnonymousPersona persona = AnonymousPersonaGenerator.derive(seedOf(i), 0);
            assertThat(AnonymousPersonaCatalog.isKnownAvatar(persona.avatarKey())).isTrue();
            assertThat(persona.alias().length()).isBetween(1, 48);
            boolean zhShape = isZhShape(persona.alias());
            boolean foreignShape = isForeignShape(persona.alias());
            assertThat(zhShape ^ foreignShape)
                    .as("别名必须命中且只命中一种词池形状: " + persona.alias())
                    .isTrue();
            zhSeen |= zhShape;
            foreignSeen |= foreignShape;
        }
        // 1024 个种子应同时覆盖两种风格（风格位取自 seed[0]&1）
        assertThat(zhSeen).as("应覆盖中文诗意风").isTrue();
        assertThat(foreignSeen).as("应覆盖外国虚构风").isTrue();
    }

    private static boolean isZhShape(String alias) {
        for (String modifier : AnonymousPersonaCatalog.ZH_MODIFIERS) {
            if (!alias.startsWith(modifier)) {
                continue;
            }
            if (AnonymousPersonaCatalog.ZH_SUBJECTS.contains(alias.substring(modifier.length()))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isForeignShape(String alias) {
        for (String trait : AnonymousPersonaCatalog.FOREIGN_TRAITS) {
            if (!alias.startsWith(trait)) {
                continue;
            }
            if (AnonymousPersonaCatalog.FOREIGN_NAMES.contains(alias.substring(trait.length()))) {
                return true;
            }
        }
        return false;
    }

    @Test
    void attemptReDerivationYieldsDistinctCandidatesWithinBound() {
        // attempt 平移保证 [0,5) 候选互异：写路径逐个比对冲突集即可，无需生成端去重
        for (int i = 0; i < 256; i++) {
            byte[] seed = seedOf(i);
            Set<String> aliases = new HashSet<>();
            for (int attempt = 0; attempt < AnonymousPersonaGenerator.MAX_ATTEMPTS; attempt++) {
                aliases.add(AnonymousPersonaGenerator.derive(seed, attempt).alias());
            }
            assertThat(aliases).hasSize(AnonymousPersonaGenerator.MAX_ATTEMPTS);
        }
        assertThatIllegalArgumentException()
                .isThrownBy(() -> AnonymousPersonaGenerator.derive(seedOf(1), AnonymousPersonaGenerator.MAX_ATTEMPTS));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> AnonymousPersonaGenerator.derive(seedOf(1), -1));
    }

    @Test
    void fallbackNicknameIsStableTwoDigit() {
        byte[] low = seedOf(1);
        low[6] = 0;
        byte[] high = seedOf(2);
        high[6] = 89;
        byte[] overflow = seedOf(3);
        overflow[6] = (byte) 0xFF;
        assertThat(AnonymousPersonaGenerator.deriveFallback(low).alias()).isEqualTo("匿名同学#10");
        assertThat(AnonymousPersonaGenerator.deriveFallback(high).alias()).isEqualTo("匿名同学#99");
        assertThat(AnonymousPersonaGenerator.deriveFallback(overflow).alias()).isEqualTo("匿名同学#85");
        // 兜底身份必须可复现：读侧随时重算都得到同一 persona
        assertThat(AnonymousPersonaGenerator.deriveFallback(low))
                .isEqualTo(AnonymousPersonaGenerator.deriveFallback(low));
        assertThat(AnonymousPersonaGenerator.deriveFallback(overflow).avatarKey())
                .isEqualTo(AnonymousPersonaCatalog.AVATARS.get((overflow[5] & 0xFF) % 16));
    }

    @Test
    void legacyDeriveIsStableAndSharesAlgorithm() {
        byte[] shortLegacyId = ByteBuffer.allocate(4).putInt(0, 2026).array();
        assertThat(AnonymousPersonaGenerator.legacyDerive(shortLegacyId))
                .isEqualTo(AnonymousPersonaGenerator.legacyDerive(shortLegacyId));
        // 短种子折叠后仍须全定义：不抛异常、不同 ID 不同身份
        byte[] anotherLegacyId = ByteBuffer.allocate(4).putInt(0, 2027).array();
        assertThat(AnonymousPersonaGenerator.legacyDerive(shortLegacyId).alias())
                .isNotEqualTo(AnonymousPersonaGenerator.legacyDerive(anotherLegacyId).alias());
        // 与主算法同源：≥7 字节种子时等价于 attempt=0 的 derive
        byte[] fullSeed = seedOf(9);
        assertThat(AnonymousPersonaGenerator.legacyDerive(fullSeed))
                .isEqualTo(AnonymousPersonaGenerator.derive(fullSeed, 0));
    }

    @Test
    void deriveSeedBindsContentScopeAndFailsClosed() {
        byte[] secret = "unit-test-secret".getBytes();
        // 同 (帖, 人) 种子恒定
        assertThat(AnonymousPersonaGenerator.deriveSeed(secret, "c1", "u1"))
                .isEqualTo(AnonymousPersonaGenerator.deriveSeed(secret, "c1", "u1"));
        // 同作者跨帖种子必须不同（跨帖不可关联的根）
        assertThat(AnonymousPersonaGenerator.deriveSeed(secret, "c1", "u1"))
                .isNotEqualTo(AnonymousPersonaGenerator.deriveSeed(secret, "c2", "u1"));
        // 密钥未配置 fail-closed，参数缺失即拒
        assertThatIllegalArgumentException()
                .isThrownBy(() -> AnonymousPersonaGenerator.deriveSeed(new byte[0], "c1", "u1"));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> AnonymousPersonaGenerator.deriveSeed(null, "c1", "u1"));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> AnonymousPersonaGenerator.deriveSeed(secret, " ", "u1"));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> AnonymousPersonaGenerator.deriveSeed(secret, "c1", null));
    }
}
