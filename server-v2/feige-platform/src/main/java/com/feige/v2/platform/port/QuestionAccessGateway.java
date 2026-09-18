package com.feige.v2.platform.port;

import java.util.Collection;
import java.util.List;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.id.PublicId;

/**
 * 题库答案授权端口（content/identity 侧实现）。
 *
 * <p>答案与普通题目的差别只在"谁可以读"，而这个结论必须由策略实现给出：
 * 平台侧不允许写"是不是老师/是不是管理员"这类判断，只能读取本端口的结论。
 *
 * <p>典型实现依据：组卷中的题目、批改场景、教师角色 + 同校 + 课程选课关系。
 */
public interface QuestionAccessGateway {

    AccessDecision decideAnswer(ViewerAccess viewer, PublicId questionId);

    /** 批量版本：缺失项按不可读处理。 */
    List<PublicId> answerReadableBy(ViewerAccess viewer, Collection<PublicId> questionIds);
}
