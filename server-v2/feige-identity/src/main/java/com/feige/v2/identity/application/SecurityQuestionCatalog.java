package com.feige.v2.identity.application;

import java.util.List;

/**
 * 密保问题固定目录（服务端唯一事实源）。
 *
 * <p>刻意不接受自由问答：题目键进入登记行与审计，"哪道题被谁登记过"可以对齐；
 * 自由问答的问题文本本身也是隐私（答案提示），且无法约束答案质量。
 * 目录一经发布即是对外契约：键不得改名，只允许追加。
 */
public final class SecurityQuestionCatalog {

    /** 单条目录项：key 是稳定键（登记/作答/审计用它对齐），label 是展示文案。 */
    public record Option(String key, String label) {

        public Option {
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("密保题目键不得为空");
            }
            if (label == null || label.isBlank()) {
                throw new IllegalArgumentException("密保题目文案不得为空");
            }
        }
    }

    /** 登记额度：2 题起（找回信道至少两道独立门槛），3 题封顶（再多正常用户答不全）。 */
    public static final int MIN_QUESTIONS = 2;
    public static final int MAX_QUESTIONS = 3;

    private static final List<Option> CATALOG = List.of(
            new Option("MOTHER_SURNAME", "你母亲的姓氏是什么？"),
            new Option("BIRTH_CITY", "你出生的城市是哪里？"),
            new Option("FIRST_SCHOOL", "你就读的第一所小学叫什么名字？"),
            new Option("CHILDHOOD_NICKNAME", "你小时候的小名或昵称是什么？"),
            new Option("FIRST_TEACHER", "你印象最深的一位小学老师的姓名是？"),
            new Option("FIRST_PET", "你养过的第一只宠物叫什么名字？"));

    private SecurityQuestionCatalog() {
    }

    /** 固定目录（顺序稳定，客户端按 key 引用）。 */
    public static List<Option> catalog() {
        return CATALOG;
    }

    /** 按键取目录项；键不在目录里返回 empty——登记与作答两侧都走这一条判定。 */
    public static Option findByKey(String key) {
        return CATALOG.stream()
                .filter(option -> option.key().equals(key))
                .findFirst()
                .orElse(null);
    }
}
