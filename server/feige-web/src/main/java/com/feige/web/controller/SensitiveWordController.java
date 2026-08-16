package com.feige.web.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.entity.SensitiveWord;
import com.feige.service.domain.content.mapper.SensitiveWordMapper;
import com.feige.web.security.PublicApi;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.stream.Collectors;

/**
 * P1-9: 敏感词公开接口
 *
 * 路径: /v1/sensitive-words/list
 * 前端（小程序）启动时拉取启用的敏感词列表
 * 无需认证，使用 @PublicApi 注解放行
 */
@RestController
@RequestMapping("/v1/sensitive-words")
@RequiredArgsConstructor
@Tag(name = "敏感词-公开接口", description = "敏感词列表拉取")
public class SensitiveWordController {

    private final SensitiveWordMapper sensitiveWordMapper;

    /**
     * 获取启用的敏感词列表（公开接口，无需登录）
     */
    @PublicApi
    @Operation(summary = "获取启用的敏感词列表")
    @GetMapping("/list")
    public CommonResult<List<String>> getEnabledWords() {
        LambdaQueryWrapper<SensitiveWord> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SensitiveWord::getState, 0)
               .select(SensitiveWord::getWord);
        List<SensitiveWord> words = sensitiveWordMapper.selectList(wrapper);
        List<String> result = words.stream()
                .map(SensitiveWord::getWord)
                .filter(StringUtils::hasText)
                .collect(Collectors.toList());
        return CommonResult.ok(result);
    }
}
