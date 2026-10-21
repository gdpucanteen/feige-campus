# -*- coding: utf-8 -*-
"""R-14 第三刀：V2AdminErrandController 按子域拆分生成器（task-37）。

只做机械搬运：新 Controller 的方法体/注解/record/私有辅助全部按原文件行区间逐字切片，
唯一的文本替换是方法引用 `V2AdminErrandController::xxx` -> 新类名::xxx（同一类内静态方法引用，
语义不变）；字段/构造器按子域裁剪后重新组装（依赖注入顺序沿用原相对顺序）。

输出到 --out 指定的 staging 目录（不直接改仓库），并由本脚本完成三类自检：
  1) 行归属：原文件每一行非空行要么在 rebuilt 段（package/imports/class 声明/字段/构造器/结尾大括号），
     要么被恰好一个或多个新文件区间覆盖（重复归属须在 duplicated 白名单里）；
  2) 端点 diff：迁移前后 (HTTP method, path) 集合与 handler/注解/请求响应类型/幂等/审计/出参闸全部一致；
  3) 成员 diff：迁移前每个方法与 record 的归一化文本都出现在迁移后（共享辅助按预期重复），且迁移后
     不出现迁移前不存在的成员文本。
"""

import argparse
import glob
import json
import os
import re
import sys

SRC = r'C:\Users\Admin\Desktop\feige-campus\server-v2\feige-web\src\main\java\com\feige\v2\web\rest\admin\V2AdminErrandController.java'

# ---------------------------------------------------------------- 原文件行区间（1-based，含两端）
# 头部（package/imports/class javadoc/@RestController/@RequestMapping/class 声明）、常量、字段、
# 构造器、以及第 1 行到第 121 行之间的空行全部按子域重写，不做逐字搬运。
REBUILT = set(range(1, 122)) | {1276}

BLOCKS = {
    'V2AdminErrandOrderController': {
        'file': 'V2AdminErrandOrderController.java',
        # 列表 / 救援队列 / 详情 / 敏感动作 / 契约形状 / 映射 / 私有
        'blocks': [(122, 145), (432, 487), (489, 529), (531, 548), (569, 624), (626, 676), (678, 727)],
        'duplicated': [],
    },
    'V2AdminErrandRiderController': {
        'file': 'V2AdminErrandRiderController.java',
        'blocks': [(147, 171), (173, 340), (342, 391), (393, 430), (550, 567), (1097, 1149), (1208, 1211)],
        # 共享参数校验：requirePageSize / requireCursor / requireId / requireApprovalRef / requireIdempotency
        'duplicated': [(692, 696), (698, 706), (714, 719), (721, 727), (861, 865)],
    },
    'V2AdminErrandConfigController': {
        'file': 'V2AdminErrandConfigController.java',
        'blocks': [(728, 746), (748, 865)],
        'duplicated': [(714, 719)],
    },
    'V2AdminErrandRiskController': {
        'file': 'V2AdminErrandRiskController.java',
        'blocks': [(867, 937), (939, 982), (984, 1088), (1090, 1095), (1151, 1179),
                   (1181, 1211), (1213, 1237), (1239, 1275)],
        'duplicated': [(692, 696), (714, 719), (721, 727), (861, 865)],
    },
}

PREFIXES = {}
SUFFIX = '}\n'

PREFIXES['V2AdminErrandOrderController'] = '''package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandApplicationService.AdminDisputeDetail;
import com.feige.v2.commerce.application.ErrandApplicationService.AdminListFilter;
import com.feige.v2.commerce.application.ErrandContactService;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason;
import com.feige.v2.commerce.domain.errand.ErrandEvidence;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiskLevel;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台跑腿工作台 · 订单子域（R-14 从 {@code V2AdminErrandController} 按子域拆出，行为不变）。
 *
 * <p>本类只承载订单工作台端点：筛选列表、救援队列、单单详情与两个敏感动作（联系方式查看、
 * 收货码重置）。URL、HTTP method、权限路由、审计动作码、请求/响应契约与异常码全部与拆分前一致；
 * 租户口径与此前相同——{@code actor.tenantId()}，请求体/查询串没有 schoolId 形参。
 *
 * <p>两个敏感动作的共同约束随方法原样迁移：能力（管理角色）+ 理由 + 审批引用（重置必带）+
 * {@code operation_audit} 一行；手机号只进响应体，收货码相关端点永不返回哈希/密文/明文。
 */
@RestController
@RequestMapping("/api/v2/admin/errand")
public class V2AdminErrandOrderController {

    private static final int MAX_PAGE_SIZE = 100;

    private final ErrandApplicationService errands;
    private final ErrandEvidenceService evidence;
    private final ErrandLocationService locations;
    private final ErrandContactService contacts;
    private final ErrandReceiptCodeService receiptCodes;
    private final AdminAuditService adminAudit;
    private final TimeProvider time;

    public V2AdminErrandOrderController(ErrandApplicationService errands,
                                        ErrandEvidenceService evidence,
                                        ErrandLocationService locations,
                                        ErrandContactService contacts,
                                        ErrandReceiptCodeService receiptCodes,
                                        AdminAuditService adminAudit,
                                        TimeProvider time) {
        this.errands = Objects.requireNonNull(errands, "errands");
        this.evidence = Objects.requireNonNull(evidence, "evidence");
        this.locations = Objects.requireNonNull(locations, "locations");
        this.contacts = Objects.requireNonNull(contacts, "contacts");
        this.receiptCodes = Objects.requireNonNull(receiptCodes, "receiptCodes");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.time = Objects.requireNonNull(time, "time");
    }

'''

PREFIXES['V2AdminErrandRiderController'] = '''package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.domain.errand.RiderDocument;
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderQualification;
import com.feige.v2.commerce.domain.support.MinuteOfDayWindow;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台跑腿工作台 · 骑手子域（R-14 从 {@code V2AdminErrandController} 按子域拆出，行为不变）。
 *
 * <p>本类只承载供给侧端点：骑手列表、审批/驳回/停用、资质等级、可服务时段/校园区域、
 * 证件照片查看。URL、HTTP method、权限路由、审计动作码（ERRAND_RIDER_*）、请求/响应契约与
 * 异常码全部与拆分前一致；租户口径一律 {@code actor.tenantId()}。
 *
 * <p>证件照片含 PII：每次查看写 {@code operation_audit}（ERRAND_RIDER_DOCUMENTS_VIEW）的约束
 * 随方法原样迁移；响应里的签名 URL 是短时效的管理端审核预览。
 */
@RestController
@RequestMapping("/api/v2/admin/errand")
public class V2AdminErrandRiderController {

    private static final int MAX_PAGE_SIZE = 100;

    private final ErrandApplicationService errands;
    private final AdminAuditService adminAudit;
    private final TimeProvider time;
    private final WalletApplicationService wallets;
    private final com.feige.v2.content.port.AuthorQueryPort authors;
    private final com.feige.v2.commerce.application.RiderApplicationService riders;
    private final MediaApplicationService mediaLibrary;

    public V2AdminErrandRiderController(ErrandApplicationService errands,
                                        AdminAuditService adminAudit,
                                        TimeProvider time,
                                        WalletApplicationService wallets,
                                        com.feige.v2.content.port.AuthorQueryPort authors,
                                        com.feige.v2.commerce.application.RiderApplicationService riders,
                                        MediaApplicationService mediaLibrary) {
        this.errands = Objects.requireNonNull(errands, "errands");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.time = Objects.requireNonNull(time, "time");
        this.wallets = Objects.requireNonNull(wallets, "wallets");
        this.authors = Objects.requireNonNull(authors, "authors");
        this.riders = Objects.requireNonNull(riders, "riders");
        this.mediaLibrary = Objects.requireNonNull(mediaLibrary, "mediaLibrary");
    }

'''

PREFIXES['V2AdminErrandConfigController'] = '''package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台跑腿工作台 · 履约配置子域（E08，R-14 从 {@code V2AdminErrandController} 按子域拆出，行为不变）。
 *
 * <p>本类只承载配置中心端点：配置看板、草稿、发布与回滚。URL、HTTP method、权限路由、
 * 审计动作码（CONFIG_PUBLISH / CONFIG_ROLLBACK）、请求/响应契约与异常码全部与拆分前一致；
 * payload 依赖规则仍由服务层经 {@code ErrandFulfillmentPolicy} 构造校验兜底（422）。
 */
@RestController
@RequestMapping("/api/v2/admin/errand")
public class V2AdminErrandConfigController {

    private final com.feige.v2.commerce.application.ErrandFulfillmentConfigService configs;
    private final AdminAuditService adminAudit;

    public V2AdminErrandConfigController(
            com.feige.v2.commerce.application.ErrandFulfillmentConfigService configs,
            AdminAuditService adminAudit) {
        this.configs = Objects.requireNonNull(configs, "configs");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
    }

'''

PREFIXES['V2AdminErrandRiskController'] = '''package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandRiskLevel;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台跑腿工作台 · 风控/救援子域（R-14 从 {@code V2AdminErrandController} 按子域拆出，行为不变）。
 *
 * <p>本类只承载风险与救援处置端点：分层 SLA 救援任务、风险误判申诉、待确认期/售后期争议裁决、
 * 风险等级登记、骑手违约回退。URL、HTTP method、权限路由、审计动作码、请求/响应契约与异常码
 * 全部与拆分前一致；事务边界仍在应用服务用例内，交付层只透传筛选值并拒绝词表外取值。
 */
@RestController
@RequestMapping("/api/v2/admin/errand")
public class V2AdminErrandRiskController {

    private static final int MAX_PAGE_SIZE = 100;

    private final ErrandApplicationService errands;
    private final com.feige.v2.commerce.application.ErrandSlaTaskService slaTasks;
    private final AdminAuditService adminAudit;

    public V2AdminErrandRiskController(ErrandApplicationService errands,
                                       com.feige.v2.commerce.application.ErrandSlaTaskService slaTasks,
                                       AdminAuditService adminAudit) {
        this.errands = Objects.requireNonNull(errands, "errands");
        this.slaTasks = Objects.requireNonNull(slaTasks, "slaTasks");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
    }

'''


# ---------------------------------------------------------------- 解析
def read_text(path):
    with open(path, 'rb') as handle:
        raw = handle.read()
    if raw.startswith(b'\xef\xbb\xbf'):
        raise SystemExit(f'源文件带 BOM，拒绝处理: {path}')
    text = raw.decode('utf-8')
    return text.replace('\r\n', '\n')


def parse_endpoints(path):
    text = read_text(path)
    lines = text.split('\n')
    base = ''
    cls = ''
    for line in lines:
        if not base:
            match = re.match(r'^@RequestMapping\("([^"]*)"\)\s*$', line)
            if match:
                base = match.group(1)
        if not cls:
            match = re.match(r'^public class (\w+)', line)
            if match:
                cls = match.group(1)
    endpoints = []
    index = 0
    while index < len(lines):
        if not re.match(r'^    @(Get|Post|Put|Patch|Delete)Mapping\(', lines[index]):
            index += 1
            continue
        annotations = []
        cursor = index
        while cursor < len(lines) and re.match(r'^    @', lines[cursor]):
            annotation = lines[cursor].strip()
            depth = annotation.count('(') - annotation.count(')')
            while depth > 0 and cursor + 1 < len(lines):
                cursor += 1
                annotation += ' ' + lines[cursor].strip()
                depth = annotation.count('(') - annotation.count(')')
            annotations.append(re.sub(r'\s+', ' ', annotation))
            cursor += 1
        signature_lines = []
        while cursor < len(lines) and not lines[cursor].rstrip().endswith('{'):
            signature_lines.append(lines[cursor].strip())
            cursor += 1
        if cursor >= len(lines):
            raise SystemExit(f'{path}: 方法签名解析失败（找不到 "{{"）')
        signature_lines.append(lines[cursor].strip())
        signature = re.sub(r'\s+', ' ', ' '.join(signature_lines))
        body_lines = []
        depth = 0
        body_cursor = cursor
        while body_cursor < len(lines):
            depth += lines[body_cursor].count('{') - lines[body_cursor].count('}')
            body_lines.append(lines[body_cursor])
            if depth == 0:
                break
            body_cursor += 1
        body = '\n'.join(body_lines)
        match = re.match(r'@(Get|Post|Put|Patch|Delete)Mapping\("([^"]*)"\)', annotations[0])
        if not match:
            raise SystemExit(f'{path}: 无法解析映射注解 {annotations[0]}')
        http = match.group(1).upper()
        method_path = match.group(2)
        full_path = (base.rstrip('/') + '/' + method_path.lstrip('/')) if method_path else base
        signature_match = re.match(r'public\s+([\w.]+)\s+(\w+)\s*\(', signature)
        if not signature_match:
            raise SystemExit(f'{path}: 无法解析方法签名 {signature}')
        request_match = re.search(
            r'@RequestBody\s+(?:@[\w.]+(?:\([^)]*\))?\s+)*([\w.]+)', signature)
        idempotency = None
        if 'requireIdempotencyKey(' in body:
            idempotency = 'requireIdempotencyKey'
        elif 'requireIdempotency(' in body:
            idempotency = 'requireIdempotency'
        endpoints.append({
            'http': http,
            'path': full_path,
            'handler': signature_match.group(2),
            'class': cls,
            'response': signature_match.group(1),
            'request': request_match.group(1) if request_match else None,
            'signature': signature,
            'annotations': annotations,
            'status': next((a for a in annotations if a.startswith('@ResponseStatus')), None),
            'idempotency': idempotency,
            'auditActions': sorted(set(re.findall(r'SensitiveAction\.([A-Z_]+)', body))),
            'gateKeys': sorted(set(
                f'{fn}:{key}' for fn, key in re.findall(
                    r'AdminStateVocabulary\.(\w+)\(\s*"([^"]+)"', body))),
            'wire': sorted(set(re.findall(r'V2Wire\.(\w+)\(', body))),
            'headers': sorted(set(re.findall(r'\.setHeader\("([^"]+)"', body))),
            'sources': sorted(set(re.findall(r'V2AdminErrandController::(\w+)', body))),
        })
        index = body_cursor + 1
    return endpoints


def collect_member_blocks(path):
    """抽取类体内的成员（方法/record/常量）归一化文本，用于迁移前后逐字对账。"""
    text = read_text(path)
    # 去注释（只用于成员切分；块内文本稍后再去注释比较）
    cleaned = re.sub(r'/\*.*?\*/', '', text, flags=re.S)
    cleaned = re.sub(r'//[^\n]*', '', cleaned)
    lines = cleaned.split('\n')
    blocks = []
    index = 0
    while index < len(lines):
        line = lines[index]
        if re.match(r'^    (?:public|private|protected|static|record)\b', line) and '(' in line:
            start = index
            depth = 0
            cursor = index
            while cursor < len(lines):
                depth += lines[cursor].count('{') - lines[cursor].count('}')
                cursor += 1
                if depth == 0:
                    break
            block = re.sub(r'\s+', ' ', ' '.join(part.strip() for part in lines[start:cursor])).strip()
            name_match = re.search(r'\b(\w+)\s*\(', block)
            blocks.append({'name': name_match.group(1) if name_match else block[:40], 'text': block})
            index = cursor
            continue
        index += 1
    return blocks


def canon_member(text):
    """类名限定静态方法引用随拆分改名（`原类::helper` -> `新类::helper`），归一化后逐字对账。"""
    return re.sub(r'V2AdminErrand\w*Controller::', 'SELF::', text)


def normalize_members(paths):
    counts = {}
    for path in paths:
        for block in collect_member_blocks(path):
            # 构造器按子域裁剪/改名属于预期的“新文本”，不参与逐字对账。
            if re.match(r'public V2AdminErrand\w*Controller\(', block['text']):
                continue
            text = canon_member(block['text'])
            counts[text] = counts.get(text, 0) + 1
    return counts


# ---------------------------------------------------------------- 生成
def build_files(source_text):
    lines = source_text.split('\n')
    if lines and lines[-1] == '':
        lines = lines[:-1]
    if len(lines) != 1276:
        raise SystemExit(f'原文件行数变化（期望 1276，实际 {len(lines)}），行区间定义需重新核对')
    if not lines[-1] == '':
        pass
    outputs = {}
    for class_name, spec in BLOCKS.items():
        parts = [PREFIXES[class_name]]
        for start, end in spec['blocks']:
            block = '\n'.join(lines[start - 1:end])
            parts.append(block)
            parts.append('\n\n')
        if spec['duplicated']:
            parts.append('    // ------------------------------------------------------------------ 共享参数校验\n')
            parts.append('    // 逐字复制自原 V2AdminErrandController：异常码与文案不变（requireIdempotency 的\n')
            parts.append('    // 既有提示文案也照原样保留，避免可观测面的行为变化）。\n')
            parts.append('\n')
            for number, (start, end) in enumerate(spec['duplicated']):
                parts.append('\n'.join(lines[start - 1:end]))
                parts.append('\n' if number == len(spec['duplicated']) - 1 else '\n\n')
        parts.append('\n'.join(lines[1275:1275]))  # 空行，保持大括号前留白
        parts.append(SUFFIX)
        content = ''.join(parts)
        content = content.replace('V2AdminErrandController::', class_name + '::')
        outputs[class_name] = content
    return outputs


def verify_attribution(lines):
    assigned = {}
    for class_name, spec in BLOCKS.items():
        for start, end in spec['blocks'] + spec['duplicated']:
            for number in range(start, end + 1):
                assigned.setdefault(number, []).append(class_name)
    problems = []
    for number in range(1, 1277):
        if number in REBUILT:
            continue
        if not lines[number - 1].strip():
            continue
        owners = assigned.get(number, [])
        if not owners:
            problems.append(f'原文件第 {number} 行既不在 rebuilt 段也没有归属：{lines[number - 1]}')
    # 预期的跨文件重复：共享私有辅助 / 共享契约 record 的逐字复制（异常码与文案不变）
    expected_duplicates = {}
    for start, end, count in [(692, 696, 3), (698, 706, 2), (714, 719, 4),
                              (721, 727, 3), (861, 865, 3), (1208, 1211, 2)]:
        for number in range(start, end + 1):
            expected_duplicates[number] = count
    for number, owners in sorted(assigned.items()):
        if number in REBUILT or not lines[number - 1].strip():
            continue
        expected = expected_duplicates.get(number, 1)
        if len(owners) != expected:
            problems.append(f'第 {number} 行归属数 {len(owners)} != 期望 {expected}：owners={owners}')
    for number in expected_duplicates:
        if len(assigned.get(number, [])) != expected_duplicates[number]:
            problems.append(f'第 {number} 行期望重复 {expected_duplicates[number]} 次，实际 {len(assigned.get(number, []))}')
    return problems


def verify_generated(out_dir, before_endpoints):
    after_endpoints = []
    for path in sorted(glob.glob(os.path.join(out_dir, '*.java'))):
        after_endpoints.extend(parse_endpoints(path))
    before_by_key = {(e['http'], e['path']): e for e in before_endpoints}
    after_by_key = {(e['http'], e['path']): e for e in after_endpoints}
    problems = []
    missing = sorted(set(before_by_key) - set(after_by_key))
    extra = sorted(set(after_by_key) - set(before_by_key))
    if missing:
        problems.append(f'迁移后缺失端点：{missing}')
    if extra:
        problems.append(f'迁移后多出端点：{extra}')
    compare_fields = ['handler', 'response', 'request', 'signature', 'annotations', 'status',
                      'idempotency', 'auditActions', 'gateKeys', 'wire', 'headers']
    diff_rows = []
    for key in sorted(set(before_by_key) & set(after_by_key)):
        before = before_by_key[key]
        after = after_by_key[key]
        changed = []
        for field in compare_fields:
            if before[field] != after[field]:
                changed.append({'field': field, 'before': before[field], 'after': after[field]})
        if changed:
            problems.append(f'端点 {key} 契约面变化：{changed}')
        diff_rows.append({'key': f'{key[0]} {key[1]}', 'changed': changed,
                          'handler': before['handler'], 'after_class': after['class']})
    # 成员逐字对账
    before_members = normalize_members([SRC])
    after_members = normalize_members(sorted(glob.glob(os.path.join(out_dir, '*.java'))))
    unknown = [text for text in after_members if text not in before_members]
    if unknown:
        problems.append(f'迁移后出现迁移前不存在的成员文本 {len(unknown)} 处：{[u[:80] for u in unknown]}')
    lost = [text for text in before_members if text not in after_members]
    if lost:
        problems.append(f'迁移后丢失成员文本 {len(lost)} 处：{[u[:80] for u in lost]}')
    delta = {text: (before_members[text], after_members.get(text, 0))
             for text in before_members if before_members[text] != after_members.get(text, 0)}
    for text in after_members:
        if text not in before_members:
            delta[text] = (0, after_members[text])
    return after_endpoints, problems, diff_rows, delta


def endpoint_table(endpoints):
    rows = ['| # | HTTP | path | handler | class | 请求体 | 响应 | 状态注解 | 幂等 | 审计动作 | 出参闸 |',
            '|---|---|---|---|---|---|---|---|---|---|---|']
    for number, entry in enumerate(sorted(endpoints, key=lambda e: (e['path'], e['http'])), 1):
        rows.append('| {n} | {http} | `{path}` | `{handler}` | `{cls}` | {request} | `{response}` | {status} | {idem} | {audit} | {gates} |'.format(
            n=number, http=entry['http'], path=entry['path'], handler=entry['handler'], cls=entry['class'],
            request=('`' + entry['request'] + '`') if entry['request'] else '—',
            response=entry['response'],
            status=entry['status'] or '—',
            idem=entry['idempotency'] or '—',
            audit=('<br>'.join('`' + a + '`' for a in entry['auditActions']) or '—'),
            gates=('<br>'.join('`' + g + '`' for g in entry['gateKeys']) or '—')))
    return '\n'.join(rows)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--out', required=True)
    parser.add_argument('--evidence', required=True)
    args = parser.parse_args()
    source_text = read_text(SRC)
    lines = source_text.split('\n')
    if lines and lines[-1] == '':
        lines = lines[:-1]
    before_endpoints = parse_endpoints(SRC)
    problems = verify_attribution(lines)
    if problems:
        print('行归属自检失败：')
        for problem in problems:
            print(' -', problem)
        sys.exit(1)
    outputs = build_files(source_text)
    os.makedirs(args.out, exist_ok=True)
    for class_name, content in outputs.items():
        path = os.path.join(args.out, BLOCKS[class_name]['file'])
        with open(path, 'w', encoding='utf-8', newline='\r\n') as handle:
            handle.write(content)
    after_endpoints, verify_problems, diff_rows, delta = verify_generated(args.out, before_endpoints)
    result = {
        'source': SRC,
        'sourceLines': len(lines),
        'before': before_endpoints,
        'after': after_endpoints,
        'endpointDiff': diff_rows,
        'memberCountDelta': {text[:60]: list(counts) for text, counts in delta.items()},
    }
    os.makedirs(args.evidence, exist_ok=True)
    with open(os.path.join(args.evidence, 'endpoint-inventory-before.json'), 'w', encoding='utf-8', newline='\n') as handle:
        json.dump(before_endpoints, handle, ensure_ascii=False, indent=2, sort_keys=True)
    with open(os.path.join(args.evidence, 'endpoint-inventory-after.json'), 'w', encoding='utf-8', newline='\n') as handle:
        json.dump(after_endpoints, handle, ensure_ascii=False, indent=2, sort_keys=True)
    with open(os.path.join(args.evidence, 'split-report.json'), 'w', encoding='utf-8', newline='\n') as handle:
        json.dump(result, handle, ensure_ascii=False, indent=2, sort_keys=True)
    print(f'before endpoints={len(before_endpoints)} after endpoints={len(after_endpoints)}')
    print(f'endpoint keys with diff={sum(1 for row in diff_rows if row["changed"])}')
    print(f'member texts before={len(normalize_members([SRC]))} after={len(normalize_members(sorted(glob.glob(os.path.join(args.out, "*.java")))))}')
    for text, counts in sorted(delta.items()):
        print(f'  count delta {counts[0]} -> {counts[1]}: {text[:100]}')
    if verify_problems:
        print('端点/成员对账失败：')
        for problem in verify_problems:
            print(' -', problem)
        sys.exit(2)
    print('OK: 端点 diff 为空、成员逐字对账通过、行归属完整')
    print('endpoint-table:')
    print(endpoint_table(before_endpoints))
    print('endpoint-table-after:')
    print(endpoint_table(after_endpoints))


if __name__ == '__main__':
    main()
