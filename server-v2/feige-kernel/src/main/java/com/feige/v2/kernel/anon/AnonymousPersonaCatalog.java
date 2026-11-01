package com.feige.v2.kernel.anon;

import java.util.List;
import java.util.Set;

/**
 * 匿名身份词池与头像目录：昵称词池常量 + 16 个预设头像 key + 昵称组合数。
 *
 * <p>为什么词池是代码常量而不是 DB 配置：persona 由种子对词池确定性派生，运行期改池会让
 * 同一 (帖, 人) 重派生出不同昵称，破坏「同帖同人恒定」承诺；且头像 key 与两端打包素材
 * 一一对应。因此改词池 = 改代码 + 测试 + 契约核对，随版本一起发布。
 *
 * <p>各列表顺序即派生索引顺序（见 {@link AnonymousPersonaGenerator}），只能尾部追加，
 * 不得重排或删除——重排等于让全体存量匿名用户当场换脸。词池样例定稿出处：
 * 仓库 docs/匿名功能PM审查与工程执行文档-2026-11-01.md §3.2/§3.3。
 */
public final class AnonymousPersonaCatalog {

    /**
     * 16 个预设头像 key，两端素材文件按 key 落位
     * （apps/mini-program/src/assets/anon/&lt;key&gt;.png，admin 同名复制）。
     */
    public static final List<String> AVATARS = List.of(
            "fox", "panda", "cat", "owl",
            "rabbit", "bear", "penguin", "frog",
            "lion", "koala", "shark", "duck",
            "deer", "raccoon", "hamster", "axolotl");

    /** 中文诗意风修饰词（32 项）：别名 = 修饰词 × 主体词；只尾部追加，不得重排。 */
    public static final List<String> ZH_MODIFIERS = List.of(
            "秋天的", "冬天的", "清晨的", "深夜的",
            "迷路的", "爱笑的", "打瞌睡的", "数星星的",
            "赶地铁的", "刚下课的", "戴耳机的", "抱西瓜的",
            "踩落叶的", "等晚霞的", "喝汽水的", "晒太阳的",
            "绕操场跑的", "抱着书的", "收雨伞的", "写日记的",
            "跳格子的", "追晚自习的", "抱暖水袋的", "听收音机的",
            "抄板书的", "啃面包的", "擦黑板的", "跳大绳的",
            "晒被子的", "挑灯夜读的", "候车檐下的", "数台阶的");

    /** 中文诗意风主体词（32 项）；只尾部追加，不得重排。 */
    public static final List<String> ZH_SUBJECTS = List.of(
            "木头", "风", "邮筒", "月亮",
            "橘猫", "汽水", "自行车", "白衬衫",
            "晚霞", "萤火虫", "梧桐", "风筝",
            "路灯", "云", "贝壳", "口琴",
            "纸飞机", "麦芽糖", "候鸟", "涂鸦",
            "月光", "邮票", "操场", "麻雀",
            "书签", "粉笔", "木马", "山楂",
            "黑板报", "跳绳", "竹蜻蜓", "二食堂");

    /**
     * 外国虚构风名字（32 项）。用虚构名替代真实人名词池，
     * 避免生成结果撞上真实用户姓名造成冒充观感；只尾部追加，不得重排。
     */
    public static final List<String> FOREIGN_NAMES = List.of(
            "杰克", "托尼", "山姆", "露娜",
            "奥利弗", "麦克斯", "妮娜", "大卫",
            "艾玛", "雨果", "莫妮卡", "皮特",
            "莉莉", "本杰明", "克洛伊", "里奥",
            "洛可", "辛迪", "米娅", "诺亚",
            "贝拉", "奥托", "菲比", "卢卡",
            "珍妮", "科林", "黛西", "汉斯",
            "奥兹", "温蒂", "马蒂", "伊娃");

    /** 外国虚构风特质词（32 项）：别名 = 特质词 × 名字；只尾部追加，不得重排。 */
    public static final List<String> FOREIGN_TRAITS = List.of(
            "戴墨镜的", "会跳舞的", "爱吃火锅的", "总迟到的",
            "抱吉他的", "攒邮票的", "爱喝奶茶的", "滑滑板的",
            "戴渔夫帽的", "讲冷笑话的", "追公交的", "养仙人掌的",
            "半夜写诗的", "穿人字拖的", "囤零食的", "看日出的",
            "攥漫画的", "修单车的", "攒硬币的", "睡上铺的",
            "煮咖啡的", "拼模型的", "寄明信片的", "背双肩包的",
            "跑早八的", "养多肉的", "弹尤克里的", "折纸鹤的",
            "啃玉米的", "系围裙的", "集贴纸的", "倒时差的");

    private static final Set<String> KNOWN_AVATARS = Set.copyOf(AVATARS);

    static {
        // 16 个 key 与 OpenAPI enum、两端素材一一对应；数量漂移或重复 key 属编程错误，类加载即失败。
        if (AVATARS.size() != 16 || KNOWN_AVATARS.size() != AVATARS.size()) {
            throw new IllegalStateException("匿名头像 key 必须恰好 16 个且互不重复: " + AVATARS);
        }
    }

    private AnonymousPersonaCatalog() {
    }

    /**
     * 判断 key 是否为预设头像。写入口（值对象校验）用它拒绝未知 key；
     * 读侧遇到未知/缺席 key 的兜底（首字母 +「匿」字）由展示层处理，不走本方法。
     */
    public static boolean isKnownAvatar(String key) {
        return key != null && KNOWN_AVATARS.contains(key);
    }

    /**
     * 当前词池的昵称组合数：中文风 32×32 + 外国风 32×32 = 2048。
     * 组合空间是碰撞率护栏（执行文档 §3.2 目标各池 ≥32 项、组合 ≥2048，已达标）。
     */
    public static long combinationCount() {
        return (long) ZH_MODIFIERS.size() * ZH_SUBJECTS.size()
                + (long) FOREIGN_TRAITS.size() * FOREIGN_NAMES.size();
    }
}
