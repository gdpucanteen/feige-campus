package com.feige.service.domain.operation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.entity.PageTemplateReleaseOutbox;
import com.feige.service.domain.operation.entity.PageTemplateRevision;
import com.feige.service.domain.operation.mapper.PageTemplateMapper;
import com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper;
import com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper;
import com.feige.service.domain.operation.service.PageTemplateDraftCommand;
import com.feige.service.domain.operation.service.PageTemplateDraftResult;
import com.feige.service.domain.operation.service.PageTemplatePublishCommand;
import com.feige.service.domain.operation.service.PageTemplateReleaseResult;
import com.feige.service.domain.operation.service.PageTemplateRollbackCommand;
import com.feige.service.domain.operation.service.PageTemplateService;
import com.feige.service.domain.operation.service.PagePreviewSchema;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Iterator;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
public class PageTemplateServiceImpl extends ServiceImpl<PageTemplateMapper, PageTemplate> implements PageTemplateService {

    private static final String REDIS_KEY_PREFIX = "page:template:";
    private static final int MAX_SCHEMA_BYTES = 500_000;
    private static final Set<String> BLOCK_TYPES = Set.of(
            "text", "title", "button", "rich-text", "image", "carousel", "video", "image-group", "grid",
            "divider", "spacer", "tabs", "card", "flex", "notice", "search-bar", "post-list", "product-card",
            "user-card", "countdown", "coupon", "ranking", "activity-card", "float-button", "html", "ad-banner",
            "step-guide", "data-stats", "weather", "progress-bar", "progress-ring", "stat-card", "icon-list",
            "contact-card", "tag-cloud", "gradient-header", "qrcode-display", "errand-list", "lottery-wheel",
            "clock-in-calendar", "rating-card", "reward-list", "exchange-grid", "wallet-card", "sign-calendar",
            "seven-day-entry", "vip-card", "invite-poster", "schedule-table", "plate-grid", "chat-entry",
            "ai-chat-entry", "rider-ranking", "secondhand-list", "party-list", "activity-signup-list");

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final PageTemplateRevisionMapper revisionMapper;
    private final PageTemplateReleaseOutboxMapper outboxMapper;

    /** Kept for existing unit tests and old callers that do not use revisions yet. */
    public PageTemplateServiceImpl(StringRedisTemplate stringRedisTemplate, ObjectMapper objectMapper) {
        this(stringRedisTemplate, objectMapper, null, null);
    }

    @Autowired
    public PageTemplateServiceImpl(StringRedisTemplate stringRedisTemplate,
                                   ObjectMapper objectMapper,
                                   PageTemplateRevisionMapper revisionMapper,
                                   PageTemplateReleaseOutboxMapper outboxMapper) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
        this.revisionMapper = revisionMapper;
        this.outboxMapper = outboxMapper;
    }

    @Override
    public List<PageTemplate> listAll(Integer schoolId) {
        LambdaQueryWrapper<PageTemplate> wrapper = new LambdaQueryWrapper<>();
        addSchoolScope(wrapper, schoolId);
        List<PageTemplate> pages = this.list(wrapper.orderByDesc(PageTemplate::getUpdateTime));
        if (schoolId != null && schoolId > 0) {
            pages.sort(Comparator.comparing((PageTemplate page) -> !schoolId.equals(page.getSchoolId()))
                    .thenComparing(PageTemplate::getUpdateTime, Comparator.nullsLast(Comparator.reverseOrder())));
        }
        return pages;
    }

    @Override
    public PageTemplate getPageById(Long id, Integer schoolId) {
        PageTemplate page = this.getById(id);
        if (page != null && !isSchoolVisible(page, schoolId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问其他学校页面");
        }
        return page;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PageTemplate savePage(PageTemplate pageTemplate) {
        if (revisionMapper == null) {
            if (pageTemplate.getId() != null) this.updateById(pageTemplate);
            else {
                pageTemplate.setStatus(0);
                this.save(pageTemplate);
            }
            return pageTemplate;
        }
        PageTemplate existing = pageTemplate.getId() == null ? null : getPageById(pageTemplate.getId(), pageTemplate.getSchoolId());
        Integer expected = existing == null ? null : valueOrZero(existing.getVersion());
        return saveDraft(new PageTemplateDraftCommand(pageTemplate.getId(), pageTemplate.getPageName(), pageTemplate.getPageKey(),
                pageTemplate.getPageType(), pageTemplate.getSchoolId(), pageTemplate.getSchema(), expected, null, pageTemplate.getUpdateBy())).template();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PageTemplateDraftResult saveDraft(PageTemplateDraftCommand command) {
        requireText(command.pageName(), "页面名称不能为空");
        requireText(command.pageKey(), "页面key不能为空");
        String schema = canonicalSchema(command.schema());
        PageTemplate existing = command.id() == null ? null : getPageById(command.id(), command.schoolId());
        if (existing == null) {
            PageTemplate page = new PageTemplate().setPageName(command.pageName().trim()).setPageKey(command.pageKey().trim())
                    .setPageType(command.pageType() == null ? 1 : command.pageType())
                    .setSchoolId(command.schoolId() == null ? 0 : command.schoolId()).setSchema(schema).setStatus(0)
                    .setVersion(0).setUpdateBy(command.actorId());
            try {
                if (!this.save(page) || page.getId() == null) {
                    // R07-BUG-9修复: 原文案"椤甸潰淇濆瓨澶辫触"为"页面保存失败"的 GBK/UTF-8 编码损坏产物
                    throw new BusinessException(ErrorCode.SYSTEM_ERROR, "页面保存失败");
                }
            } catch (DataIntegrityViolationException duplicate) {
                throw duplicatePageKey(duplicate);
            }
            PageTemplateRevision revision = createRevision(page, schema, "SAVE", command.actorId());
            page.setDraftVersionId(revision.getId());
            updateDraftPointer(page, 0);
            PageTemplate persisted = getPageById(page.getId(), command.schoolId());
            if (persisted != null) page = persisted;
            return new PageTemplateDraftResult(page, revision);
        }
        int expected = command.expectedVersion() == null ? valueOrZero(existing.getVersion()) : command.expectedVersion();
        if (valueOrZero(existing.getVersion()) != expected) throw conflict();
        PageTemplateRevision revision = createRevision(existing, schema, "SAVE", command.actorId());
        UpdateWrapper<PageTemplate> update = new UpdateWrapper<PageTemplate>().eq("id", existing.getId())
                .eq("version", expected).set("page_name", command.pageName().trim())
                .set("page_key", command.pageKey().trim()).set("page_type", command.pageType() == null ? existing.getPageType() : command.pageType())
                .set("schema", schema).set("draft_version_id", revision.getId())
                .set("update_by", command.actorId()).set("version", expected + 1);
        try {
            if (!this.update(update)) throw conflict();
        } catch (DataIntegrityViolationException duplicate) {
            throw duplicatePageKey(duplicate);
        }
        return new PageTemplateDraftResult(getPageById(existing.getId(), command.schoolId()), revision);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteById(Long id, Integer schoolId) {
        PageTemplate page = getPageById(id, schoolId);
        if (page == null) return;
        this.removeById(id);
        runAfterCommit(() -> clearCache(page.getPageKey(), page.getSchoolId()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publish(Long id, Integer schoolId) {
        if (revisionMapper == null) {
            PageTemplate page = getPageById(id, schoolId);
            if (page == null) throw new BusinessException(ErrorCode.NOT_FOUND, "页面不存在");
            page.setStatus(1);
            this.updateById(page);
            runAfterCommit(() -> updateRedisCache(page, null));
            return;
        }
        PageTemplate page = getPageById(id, schoolId);
        if (page == null) throw new BusinessException(ErrorCode.NOT_FOUND, "页面不存在");
        publish(new PageTemplatePublishCommand(id, schoolId, valueOrZero(page.getVersion()), page.getDraftVersionId(), null, null, page.getUpdateBy()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PageTemplateReleaseResult publish(PageTemplatePublishCommand command) {
        PageTemplate page = getPageById(command.id(), command.schoolId());
        if (page == null) throw new BusinessException(ErrorCode.NOT_FOUND, "页面不存在");
        Long revisionId = command.revisionId() == null ? page.getDraftVersionId() : command.revisionId();
        PageTemplateRevision revision = revisionId == null ? null : revisionMapper.selectById(revisionId);
        if (revision == null || !page.getId().equals(revision.getTemplateId())) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "发布版本不存在");
        String canonical = canonicalSchema(revision.getSchema());
        String releaseId = command.releaseId() == null || command.releaseId().isBlank() ? UUID.randomUUID().toString() : command.releaseId().trim();
        PageTemplateReleaseOutbox existingRelease = findRelease(releaseId);
        if (existingRelease != null) {
            String existingState = existingRelease.getState();
            if (!"FAILED".equals(existingState)) {
                return new PageTemplateReleaseResult(releaseId, existingRelease.getTemplateId(), existingRelease.getRevisionId(),
                        valueOrZero(page.getVersion()), existingState);
            }
            outboxMapper.update(new UpdateWrapper<PageTemplateReleaseOutbox>().eq("id", existingRelease.getId())
                    .set("template_id", page.getId()).set("revision_id", revisionId).set("school_id", page.getSchoolId())
                    .set("state", "PENDING").set("attempts", 0).set("next_attempt_at", LocalDateTime.now())
                    .set("last_error", null).set("processed_at", null));
        }
        int expected = command.expectedVersion() == null ? valueOrZero(page.getVersion()) : command.expectedVersion();
        boolean retryingPublishedRelease = existingRelease != null
                && "FAILED".equals(existingRelease.getState())
                && revision.getId().equals(page.getPublishedVersionId())
                && Integer.valueOf(1).equals(page.getStatus());
        if (!retryingPublishedRelease && valueOrZero(page.getVersion()) != expected) throw conflict();
        if (revision.getId().equals(page.getPublishedVersionId()) && Integer.valueOf(1).equals(page.getStatus())) {
            if (existingRelease != null) {
                PageTemplate published = getPageById(page.getId(), command.schoolId());
                runAfterCommit(() -> updateRedisCache(published, revision));
                return new PageTemplateReleaseResult(releaseId, page.getId(), revision.getId(), valueOrZero(page.getVersion()), "PENDING");
            }
            return new PageTemplateReleaseResult(releaseId, page.getId(), revision.getId(), valueOrZero(page.getVersion()), "SUCCEEDED");
        }
        UpdateWrapper<PageTemplate> update = new UpdateWrapper<PageTemplate>().eq("id", page.getId())
                .eq("version", expected).set("status", 1).set("schema", canonical)
                .set("published_version_id", revision.getId()).set("published_at", LocalDateTime.now())
                .set("version", expected + 1);
        if (!this.update(update)) throw conflict();
        PageTemplateReleaseOutbox outbox = new PageTemplateReleaseOutbox().setReleaseId(releaseId).setTemplateId(page.getId())
                .setRevisionId(revision.getId()).setSchoolId(page.getSchoolId()).setState("PENDING").setAttempts(0).setNextAttemptAt(LocalDateTime.now());
        if (existingRelease == null) {
            try {
                outboxMapper.insert(outbox);
            } catch (org.springframework.dao.DuplicateKeyException duplicate) {
                PageTemplateReleaseOutbox concurrent = findRelease(releaseId);
                if (concurrent != null) {
                    return new PageTemplateReleaseResult(releaseId, concurrent.getTemplateId(), concurrent.getRevisionId(),
                            valueOrZero(page.getVersion()), concurrent.getState());
                }
                throw duplicate;
            }
        }
        PageTemplate published = getPageById(page.getId(), command.schoolId());
        runAfterCommit(() -> updateRedisCache(published, revision));
        return new PageTemplateReleaseResult(releaseId, page.getId(), revision.getId(), valueOrZero(published.getVersion()), "PENDING");
    }

    @Override
    public PageTemplate getPublishedByKey(String pageKey, Integer schoolId) {
        String pointer = readValue(currentRevisionKey(pageKey, schoolId));
        if (pointer != null) {
            PageTemplate cached = readCachedPage(revisionKey(pageKey, schoolId, pointer));
            if (cached != null) return cached;
        }
        String legacyPointer = readValue(legacyCurrentVersionKey(pageKey, schoolId));
        if (legacyPointer != null) {
            PageTemplate cached = readCachedPage(legacyRevisionKey(pageKey, schoolId, legacyPointer));
            if (cached != null) return cached;
        }
        PageTemplate page = findPublishedPage(pageKey, schoolId);
        if (page != null) {
            PageTemplateRevision revision = page.getPublishedVersionId() == null || revisionMapper == null ? null : revisionMapper.selectById(page.getPublishedVersionId());
            if (revision != null) page.setSchema(revision.getSchema());
            PageTemplate finalPage = page;
            PageTemplateRevision finalRevision = revision;
            runAfterCommit(() -> updateRedisCache(finalPage, finalRevision));
        }
        return page;
    }

    @Override
    public PageResult<PageTemplateRevision> listVersions(long templateId, int page, int pageSize, Integer schoolId) {
        if (getPageById(templateId, schoolId) == null) throw new BusinessException(ErrorCode.NOT_FOUND, "页面不存在");
        // R07-BUG-8修复: 分页参数夹紧
        page = Math.max(page, 1);
        if (pageSize > 100) pageSize = 100;
        pageSize = Math.max(pageSize, 1);
        if (revisionMapper == null) return PageResult.empty(page, pageSize);
        Page<PageTemplateRevision> result = revisionMapper.selectPage(new Page<>(page, pageSize), new LambdaQueryWrapper<PageTemplateRevision>()
                .eq(PageTemplateRevision::getTemplateId, templateId).orderByDesc(PageTemplateRevision::getRevisionNo));
        return PageResult.from(result);
    }

    @Override
    public PageTemplateRevision getVersion(long templateId, long revisionId, Integer schoolId) {
        if (getPageById(templateId, schoolId) == null) throw new BusinessException(ErrorCode.NOT_FOUND, "页面不存在");
        if (revisionMapper == null) return null;
        PageTemplateRevision revision = revisionMapper.selectById(revisionId);
        if (revision == null || !Long.valueOf(templateId).equals(revision.getTemplateId())) throw new BusinessException(ErrorCode.NOT_FOUND, "页面版本不存在");
        return revision;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PageTemplateDraftResult rollback(PageTemplateRollbackCommand command) {
        PageTemplateRevision target = getVersion(command.id(), command.targetRevisionId(), command.schoolId());
        PageTemplate page = getPageById(command.id(), command.schoolId());
        int expected = command.expectedVersion() == null ? valueOrZero(page.getVersion()) : command.expectedVersion();
        if (valueOrZero(page.getVersion()) != expected) throw conflict();
        String schema = canonicalSchema(target.getSchema());
        PageTemplateRevision revision = createRevision(page, schema, "ROLLBACK", command.actorId());
        if (!this.update(new UpdateWrapper<PageTemplate>().eq("id", page.getId()).eq("version", expected)
                .set("schema", schema).set("draft_version_id", revision.getId()).set("version", expected + 1))) throw conflict();
        return new PageTemplateDraftResult(getPageById(page.getId(), command.schoolId()), revision);
    }

    @Override
    public String validateSchema(String schema) {
        return canonicalSchema(schema);
    }

    @Override
    public PagePreviewSchema getPreviewSchema(long id, Integer schoolId) {
        PageTemplate page = getPageById(id, schoolId);
        if (page == null) throw new BusinessException(ErrorCode.NOT_FOUND, "页面不存在");
        if (page.getDraftVersionId() != null && revisionMapper != null) {
            PageTemplateRevision draft = revisionMapper.selectById(page.getDraftVersionId());
            if (draft != null && Long.valueOf(id).equals(draft.getTemplateId()) && draft.getSchema() != null) {
                return new PagePreviewSchema(id, page.getPageName(), page.getPageKey(),
                        PagePreviewSchema.SOURCE_DRAFT, draft.getId(), draft.getSchema());
            }
        }
        if (page.getPublishedVersionId() != null && revisionMapper != null) {
            PageTemplateRevision published = revisionMapper.selectById(page.getPublishedVersionId());
            if (published != null && Long.valueOf(id).equals(published.getTemplateId()) && published.getSchema() != null) {
                return new PagePreviewSchema(id, page.getPageName(), page.getPageKey(),
                        PagePreviewSchema.SOURCE_PUBLISHED, published.getId(), published.getSchema());
            }
        }
        return new PagePreviewSchema(id, page.getPageName(), page.getPageKey(),
                PagePreviewSchema.SOURCE_LEGACY, null, page.getSchema());
    }

    private PageTemplateRevision createRevision(PageTemplate page, String schema, String source, String actorId) {
        if (revisionMapper == null) throw new BusinessException(ErrorCode.SYSTEM_ERROR, "页面版本服务未初始化");
        Integer max = revisionMapper.selectList(new LambdaQueryWrapper<PageTemplateRevision>().eq(PageTemplateRevision::getTemplateId, page.getId())
                .orderByDesc(PageTemplateRevision::getRevisionNo).last("LIMIT 1")).stream().findFirst().map(PageTemplateRevision::getRevisionNo).orElse(0);
        PageTemplateRevision revision = new PageTemplateRevision().setTemplateId(page.getId()).setRevisionNo(max + 1).setSchema(schema)
                .setSchemaHash(sha256(schema)).setSource(source).setValidationState("VALID").setCreatedBy(actorId);
        revisionMapper.insert(revision);
        if (revision.getId() == null) throw new BusinessException(ErrorCode.SYSTEM_ERROR, "页面版本创建失败");
        return revision;
    }

    private void updateDraftPointer(PageTemplate page, int expectedVersion) {
        if (page.getId() == null || page.getDraftVersionId() == null) return;
        this.update(new UpdateWrapper<PageTemplate>().eq("id", page.getId()).eq("version", expectedVersion)
                .set("draft_version_id", page.getDraftVersionId()).set("version", expectedVersion + 1));
    }

    private PageTemplate findPublishedPage(String pageKey, Integer schoolId) {
        if (schoolId != null && schoolId > 0) {
            PageTemplate exact = this.getOne(new LambdaQueryWrapper<PageTemplate>().eq(PageTemplate::getPageKey, pageKey).eq(PageTemplate::getStatus, 1)
                    .eq(PageTemplate::getSchoolId, schoolId), false);
            if (exact != null) return exact;
            return this.getOne(new LambdaQueryWrapper<PageTemplate>().eq(PageTemplate::getPageKey, pageKey).eq(PageTemplate::getStatus, 1)
                    .and(w -> w.eq(PageTemplate::getSchoolId, 0).or().isNull(PageTemplate::getSchoolId)), false);
        }
        return this.getOne(new LambdaQueryWrapper<PageTemplate>().eq(PageTemplate::getPageKey, pageKey).eq(PageTemplate::getStatus, 1)
                .orderByDesc(PageTemplate::getUpdateTime), false);
    }

    private PageTemplateReleaseOutbox findRelease(String releaseId) {
        if (outboxMapper == null) return null;
        return outboxMapper.selectOne(new LambdaQueryWrapper<PageTemplateReleaseOutbox>().eq(PageTemplateReleaseOutbox::getReleaseId, releaseId));
    }

    private void updateRedisCache(PageTemplate page, PageTemplateRevision revision) {
        if (page == null || page.getPageKey() == null || page.getSchema() == null || stringRedisTemplate == null) return;
        try {
            String json = objectMapper.writeValueAsString(page);
            String pointer = revision == null ? String.valueOf(page.getPublishedVersionId() == null ? 0 : page.getPublishedVersionId()) : String.valueOf(revision.getId());
            stringRedisTemplate.opsForValue().set(revisionKey(page.getPageKey(), page.getSchoolId(), pointer), json, 7, TimeUnit.DAYS);
            stringRedisTemplate.opsForValue().set(currentRevisionKey(page.getPageKey(), page.getSchoolId()), pointer, 8, TimeUnit.DAYS);
            String legacyVersion = page.getUpdateTime() == null ? "0" : String.valueOf(page.getUpdateTime().toEpochSecond(java.time.ZoneOffset.UTC));
            stringRedisTemplate.opsForValue().set(legacyRevisionKey(page.getPageKey(), page.getSchoolId(), legacyVersion), json, 7, TimeUnit.DAYS);
            stringRedisTemplate.opsForValue().set(legacyCurrentVersionKey(page.getPageKey(), page.getSchoolId()), legacyVersion, 8, TimeUnit.DAYS);
        } catch (Exception e) {
            log.warn("页面模板缓存更新失败: pageKey={}, error={}", page.getPageKey(), e.getMessage());
        }
    }

    private PageTemplate readCachedPage(String key) {
        try {
            String cached = readValue(key);
            return cached == null ? null : objectMapper.readValue(cached, PageTemplate.class);
        } catch (Exception e) {
            log.warn("页面模板缓存反序列化失败: key={}, error={}", key, e.getMessage());
            return null;
        }
    }

    private void clearCache(String pageKey, Integer schoolId) {
        if (stringRedisTemplate == null || pageKey == null) return;
        String pointer = readValue(currentRevisionKey(pageKey, schoolId));
        if (pointer != null) stringRedisTemplate.delete(revisionKey(pageKey, schoolId, pointer));
        stringRedisTemplate.delete(currentRevisionKey(pageKey, schoolId));
        String legacyPointer = readValue(legacyCurrentVersionKey(pageKey, schoolId));
        if (legacyPointer != null) stringRedisTemplate.delete(legacyRevisionKey(pageKey, schoolId, legacyPointer));
        stringRedisTemplate.delete(legacyCurrentVersionKey(pageKey, schoolId));
    }

    private String readValue(String key) {
        return stringRedisTemplate == null ? null : stringRedisTemplate.opsForValue().get(key);
    }

    private void runAfterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    private String canonicalSchema(String schema) {
        if (schema == null || schema.isBlank()) return "{\"schemaVersion\":1,\"blocks\":[]}";
        if (schema.length() > MAX_SCHEMA_BYTES) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "页面配置超过500KB");
        try {
            JsonNode parsed = objectMapper.readTree(schema);
            com.fasterxml.jackson.databind.node.ObjectNode root;
            if (parsed != null && parsed.isArray()) {
                root = objectMapper.createObjectNode();
                root.put("schemaVersion", 1);
                root.set("blocks", parsed);
            } else if (parsed != null && parsed.isObject()) {
                root = (com.fasterxml.jackson.databind.node.ObjectNode) parsed;
                // Older editor releases used `components` and `version`; normalize them
                // at the service boundary so admin and mini-program share one contract.
                if (!root.has("blocks") && root.get("components") != null && root.get("components").isArray()) {
                    root.set("blocks", root.get("components"));
                }
                if (!root.has("schemaVersion")) {
                    JsonNode legacyVersion = root.get("version");
                    root.put("schemaVersion", legacyVersion != null && legacyVersion.isNumber() ? legacyVersion.asInt() : 1);
                }
            } else throw new IllegalArgumentException("schema must be object or array");
            if (root.path("schemaVersion").asInt(1) != 1) throw new IllegalArgumentException("unsupported schema version");
            JsonNode blocks = root.get("blocks");
            if (blocks == null || !blocks.isArray() || blocks.size() > 100) throw new IllegalArgumentException("invalid blocks");
            Set<String> ids = new HashSet<>();
            for (JsonNode block : blocks) {
                if (!block.isObject() || !block.has("id") || !block.get("id").isTextual() || block.get("id").asText().isBlank()
                        || !block.has("type") || !block.get("type").isTextual() || !BLOCK_TYPES.contains(block.get("type").asText())
                        || !block.has("props") || !block.get("props").isObject()
                        || !ids.add(block.get("id").asText())) throw new IllegalArgumentException("invalid block");
                inspectSchemaNode(block.get("props"), 0);
            }
            String canonical = objectMapper.writeValueAsString(root);
            if (canonical.length() > MAX_SCHEMA_BYTES) throw new IllegalArgumentException("schema too large");
            return canonical;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "页面配置JSON格式无效");
        }
    }

    private void inspectSchemaNode(JsonNode node, int depth) {
        if (depth > 8) throw new IllegalArgumentException("schema nesting too deep");
        if (node == null || node.isValueNode()) return;
        if (node.isObject()) {
            Iterator<java.util.Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                java.util.Map.Entry<String, JsonNode> field = fields.next();
                JsonNode value = field.getValue();
                if (value.isTextual() && isUrlField(field.getKey())) {
                    String url = value.asText().trim();
                    String lower = url.toLowerCase(java.util.Locale.ROOT);
                    boolean protocol = lower.matches("^[a-z][a-z\\d+.-]*:.*");
                    if (lower.startsWith("javascript:") || lower.startsWith("vbscript:") || lower.startsWith("data:")
                            || lower.startsWith("file:") || lower.startsWith("//")
                            || (!"actionUrl".equals(field.getKey()) && protocol && !lower.startsWith("https:"))) {
                        throw new IllegalArgumentException("unsafe url");
                    }
                    if ("actionUrl".equals(field.getKey()) && !isAllowedActionUrl(url)) throw new IllegalArgumentException("unsafe action url");
                }
                inspectSchemaNode(value, depth + 1);
            }
        } else if (node.isArray()) {
            for (JsonNode value : node) inspectSchemaNode(value, depth + 1);
        }
    }

    private boolean isUrlField(String key) {
        return Set.of("actionUrl", "url", "src", "poster", "image", "imageUrl", "avatar").contains(key);
    }

    private boolean isAllowedActionUrl(String value) {
        if (value.startsWith("/") && !value.startsWith("//")) return true;
        if (value.matches("(?i)^tel:[\\d+\\-\\s()]+$")) return true;
        try {
            java.net.URI uri = java.net.URI.create(value);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && ("feige.com".equalsIgnoreCase(uri.getHost()) || uri.getHost().toLowerCase(java.util.Locale.ROOT).endsWith(".feige.com"));
        } catch (Exception ignored) {
            return false;
        }
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private BusinessException conflict() {
        return new BusinessException(ErrorCode.CONCURRENT_UPDATE_FAILED, "页面已被其他管理员更新，请刷新后重试");
    }

    private BusinessException duplicatePageKey(DataIntegrityViolationException cause) {
        return new BusinessException(ErrorCode.CONFLICT, "page key already exists", cause);
    }

    private void requireText(String value, String message) {
        if (value == null || value.isBlank()) throw new BusinessException(ErrorCode.VALIDATION_ERROR, message);
    }

    private int valueOrZero(Integer value) {
        return value == null ? 0 : value;
    }

    private boolean isSchoolVisible(PageTemplate page, Integer schoolId) {
        return schoolId == null || schoolId <= 0 || page.getSchoolId() == null || page.getSchoolId() <= 0 || schoolId.equals(page.getSchoolId());
    }

    private void addSchoolScope(LambdaQueryWrapper<PageTemplate> wrapper, Integer schoolId) {
        if (schoolId != null && schoolId > 0) wrapper.and(w -> w.eq(PageTemplate::getSchoolId, schoolId).or().eq(PageTemplate::getSchoolId, 0).or().isNull(PageTemplate::getSchoolId));
    }

    private String currentRevisionKey(String pageKey, Integer schoolId) {
        return REDIS_KEY_PREFIX + (schoolId == null ? 0 : schoolId) + ":" + pageKey + ":current_revision";
    }

    private String revisionKey(String pageKey, Integer schoolId, String revision) {
        return REDIS_KEY_PREFIX + (schoolId == null ? 0 : schoolId) + ":" + pageKey + ":r" + revision;
    }

    private String legacyCurrentVersionKey(String pageKey, Integer schoolId) {
        return REDIS_KEY_PREFIX + (schoolId == null ? 0 : schoolId) + ":" + pageKey + ":current_version";
    }

    private String legacyRevisionKey(String pageKey, Integer schoolId, String version) {
        return REDIS_KEY_PREFIX + (schoolId == null ? 0 : schoolId) + ":" + pageKey + ":v" + version;
    }
}
