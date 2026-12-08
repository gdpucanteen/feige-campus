package com.feige.v2.commerce.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;

/** 版本化的骑手培训题库与服务端评分事实。 */
final class RiderTrainingExamPolicy {

    static final String CURRENT_VERSION = "rider-training-2026-11-v1";
    static final int PASS_SCORE = 80;

    private static final List<Integer> CORRECT_OPTIONS = List.of(
            1, 1, 1, 1, 2, 1, 2, 1, 2, 2, 1, 1, 1, 2, 2, 1, 1, 2, 1, 1);
    private static final List<String> QUESTION_IDS = questionIds();

    private RiderTrainingExamPolicy() {
    }

    static List<String> questionIds() {
        List<String> ids = new ArrayList<>();
        for (int index = 1; index <= 20; index++) {
            ids.add(CURRENT_VERSION + "-q" + String.format("%02d", index));
        }
        return List.copyOf(ids);
    }

    static Grade grade(String version, List<RiderApplicationService.TrainingExamAnswer> answers) {
        if (!CURRENT_VERSION.equals(version)) {
            throw ErrorCode.CONFLICT.of("骑手培训考试版本已更新，请重新打开考试");
        }
        Objects.requireNonNull(answers, "answers");
        if (answers.size() != QUESTION_IDS.size()) {
            throw ErrorCode.VALIDATION_FAILED.of("必须提交当前考试的全部 20 道题目");
        }

        Map<String, Integer> selected = new LinkedHashMap<>();
        for (RiderApplicationService.TrainingExamAnswer answer : answers) {
            if (answer == null || !QUESTION_IDS.contains(answer.questionId())
                    || answer.selectedOption() < 0 || answer.selectedOption() > 3
                    || selected.putIfAbsent(answer.questionId(), answer.selectedOption()) != null) {
                throw ErrorCode.VALIDATION_FAILED.of("培训考试答案包含重复题目、未知题目或无效选项");
            }
        }
        if (selected.size() != QUESTION_IDS.size()) {
            throw ErrorCode.VALIDATION_FAILED.of("培训考试答案缺少题目");
        }

        int correct = 0;
        StringBuilder answerFacts = new StringBuilder("{");
        for (int index = 0; index < QUESTION_IDS.size(); index++) {
            String id = QUESTION_IDS.get(index);
            int selectedOption = selected.get(id);
            if (selectedOption == CORRECT_OPTIONS.get(index)) correct++;
            if (index > 0) answerFacts.append(',');
            answerFacts.append('"').append(id).append("\":").append(selectedOption);
        }
        answerFacts.append('}');
        return new Grade(correct * 100 / QUESTION_IDS.size(), correct, answerFacts.toString());
    }

    record Grade(int score, int correctCount, String answerFactsJson) {
    }
}
