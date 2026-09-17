# R07 审查报告 — operation / rating / course 域（只读审查）

- 审查范围: `server/feige-service/src/main/java/com/feige/service/domain/operation`（34 文件）、`.../domain/rating`（10 文件）、`.../domain/course`（13 文件），共 57 个 .java，全部逐一完整读取。
- Mapper XML: `server/feige-service/src/main/resources` 与 `server/feige-web/src/main/resources` 下不存在任何 mapper XML（全项目仅 `logback-spring.xml`），三域均为 MyBatis-Plus 注解/Wrapper 方式，无 `${}` 注入面。
- 审查方式: 逐行分析 + 调用方/DDL/配置交叉验证（Controller、`docker/mysql/init/*.sql`、`db/migration/*.sql`、`application.yml`、`MybatisPlusConfig`、管理端前端 `apps/admin`）。

---

### BUG-1 [P1] bbs_announcement 表列名与实体映射不一致，公告模块所有 SQL 运行时报错（模块完全不可用）
- 文件/行号:
  - `server/feige-service/src/main/java/com/feige/service/domain/operation/entity/Announcement.java:36-57`
  - DDL: `docker/mysql/init/05_announcement_migration.sql:4-20`、`server/feige-web/src/main/resources/db/migration/V20__sync_init_scripts.sql:48-65`
- 现有代码片段:
  ```java
  // Announcement.java —— 无任何显式 @TableField 列名映射
  private Integer schoolId;
  private Integer sortWeight;
  private String createBy;
  @TableField(fill = FieldFill.INSERT)
  private LocalDateTime createTime;
  ```
  ```sql
  -- DDL（两处一致）列名为 camelCase：
  `schoolId` INT ... COMMENT '学校ID，0=全局公告',
  `sortWeight` INT ..., `createBy` VARCHAR(32) ..., `createTime` DATETIME ..., `updateTime` DATETIME ...
  ```
- 问题: MyBatis-Plus 全局 `db-config.table-underline` 默认 true（`application.yml` 未关闭），无 `@TableField` 的属性按蛇形派生列名：`schoolId→school_id`、`sortWeight→sort_weight`、`createBy→create_by`、`createTime→create_time`、`updateTime→update_time`。而表列名是 camelCase。机制: MP 生成的 INSERT 列清单 / SELECT 列清单 / WHERE 条件全部引用不存在的列。触发条件: 任意公告操作（`createAnnouncement` 的 `save()`、`pageAnnouncements` 的 `page()`、publish/unpublish/removeById）。后果: 每次调用抛 `Unknown column 'school_id' in 'field list'`，公告创建/列表/发布/下架/删除全链路 500，模块上线即不可用。单测全部为 Mockito（`MybatisPlusTestBase` 仅初始化 TableInfo 缓存，不执行真实 SQL），故未被发现。
- 修复: 给实体补显式映射（与表列名对齐）:
  ```java
  @TableField("schoolId") private Integer schoolId;
  @TableField("sortWeight") private Integer sortWeight;
  @TableField("createBy") private String createBy;
  @TableField(value = "createTime", fill = FieldFill.INSERT) private LocalDateTime createTime;
  @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE) private LocalDateTime updateTime;
  ```
  或将两处 DDL 列名统一改为 snake_case（`school_id` 等）并同步索引定义。

### BUG-2 [P1] bbs_announcement 未加入多租户 IGNORE_TABLES，“0=全局公告”语义被 TenantLine 拦截器破坏
- 文件/行号:
  - `server/feige-web/src/main/java/com/feige/web/config/MybatisPlusConfig.java:39-70`（IGNORE_TABLES 无 `bbs_announcement`）、`76-96`（TenantLineInnerInterceptor）
  - `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/AnnouncementServiceImpl.java:44-58`（pagePublished）、`28-42`（pageAnnouncements）
- 现有代码片段:
  ```java
  // AnnouncementServiceImpl.pagePublished —— 手动实现"本校 + 全局"合并查询
  if (schoolId != null && schoolId > 0) {
      wrapper.and(w -> w.eq(Announcement::getSchoolId, schoolId)
                        .or().eq(Announcement::getSchoolId, 0));
  }
  ```
- 问题: 机制: `bbs_announcement` 不在 IGNORE_TABLES 中，TenantLine 拦截器会给每条公告 SQL 追加 `AND school_id = <JWT学校ID>`（未登录为 0）。于是最终 SQL 变为 `... AND (school_id=5 OR school_id=0) AND school_id=5`，`OR school_id=0` 分支永远无法命中。触发条件: 任意登录的在校学生（tenant>0）查看公告列表，或超管（JWT 无 schoolId→tenant=0）打开管理端公告列表。后果: ① 全局公告（school_id=0）对所有登录学生不可见——`Announcement.schoolId` 注释与 `AnnouncementController.AnnouncementRequest.schoolId=0 默认全局` 明确定义了全局语义；② 超管在管理端只能看到全局公告，看不到各校公告，手动过滤逻辑整体失效。该项目自身约定（IGNORE_TABLES 注释及 `bbs_bbsconfig`/`bbs_examine_question` 先例）明确要求"支持全局+学校级数据"的表必须排除多租户注入，此表被遗漏。同类风险: `bbs_adv`（`adminCreateAdv` 中 DTO `schoolId` 缺省为 0，super admin 建的全局广告对登录学生同样不可见）。
- 修复: 在 `IGNORE_TABLES` 中加入 `"bbs_announcement"`（如确认广告也支持全局语义，一并加入 `"bbs_adv"`），全局/本校合并过滤继续由 Service 层手动控制。

### BUG-3 [P1] adminDeleteAdv 把 adv_state 置为 1（=上线态），“删除广告”后广告仍对外展示
- 文件/行号: `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/OperationManagementServiceImpl.java:112-121`
- 现有代码片段:
  ```java
  public void adminDeleteAdv(String advId) {
      // SVC-OP-01修复: 改为逻辑删除，防止已发布广告引用失效
      advertisementMapper.update(null,
          new LambdaUpdateWrapper<Advertisement>()
              .eq(Advertisement::getId, advId)
              .set(Advertisement::getAdvState, 1) // 1=已下架/逻辑删除
  ```
- 问题: 机制: adv_state 的真实语义由其余代码定义——C 端 `getAdvList`（`OperationManagementServiceImpl.java:33-42`）以 `eq(advState, 1)` 作为"对外可见"的过滤条件；`adminCreateAdv`（:82-93）注释"默认上线"把 0 改写为 1；`AdminAdvertisementController.create` 默认 `advState=0` 经 service 变为 1 后创建的广告即上线。即 **1=正常/上线，0=下架**。本方法注释"1=已下架/逻辑删除"与事实相反，把"删除"实现为置 1。触发条件: 管理端点击删除（`apps/admin/src/views/business/ad-manage.vue` 的 `handleDelete` → `DELETE /v1/admin/adv/{id}`）。后果: 删除操作对 C 端毫无效果，甚至可把原本已下架（adv_state=0）的广告"删除"后重新上线展示。
- 修复: 将删除实现为 `.set(Advertisement::getAdvState, 0)`（下架态），或引入独立 `deleted` 逻辑删除列（`@TableLogic`），同时保持 `getAdvList` 的 `advState=1` 过滤不变。

### BUG-4 [P1] 管理端广告前后端字段契约不匹配，叠加 adminUpdateAdv 无条件覆盖状态字段：编辑保存必把广告强制下架、上下架开关完全失效、图片/链接丢失
- 文件/行号:
  - `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/OperationManagementServiceImpl.java:96-110`（adminUpdateAdv）
  - `server/feige-web/src/main/java/com/feige/web/controller/admin/AdminAdvertisementController.java:63-93`（update + AdvDTO，验证）
  - 前端: `apps/admin/src/views/business/ad-manage.vue`（handleSave/handleToggleState）、`apps/admin/src/api/modules.ts:737-750`（验证）
- 现有代码片段:
  ```java
  // adminUpdateAdv —— 基本类型字段无条件覆盖
  wrapper.set(Advertisement::getAdvState, adv.getAdvState());
  wrapper.set(Advertisement::getIsShow, adv.getIsShow());
  wrapper.set(Advertisement::getAdvOrder, adv.getAdvOrder());
  ```
  前端 `handleSave` 提交 `{ title, imageUrl, linkUrl, showPosition, sort, startTime, endTime, state, schoolId }`；后端 `AdvDTO` 字段为 `imageUrls/content/advOrder/advState/isShow`。
- 问题: 机制+后果:
  1. **编辑保存必下架**: 前端不发送 `advState` → DTO 为 null → Controller 显式置 0（`AdminAdvertisementController.java:75`）→ `adminUpdateAdv` 无条件写 `adv_state=0` → C 端列表（adv_state=1 才可见）广告立即消失，且管理端无任何提示。
  2. **上下架开关失效**: `handleToggleState` 提交 `{...row, state: 0/1}`，`row` 展开自后端返回实体，携带原 `advState` 原值；后端只认 `advState` → 状态永远写回原值，开关点击无效果。
  3. **字段丢失**: `imageUrl`(前端) ≠ `imageUrls`(后端)、`sort` ≠ `advOrder`、`linkUrl` 无对应字段 → 新建广告无图片、排序恒 0、跳转链接整体丢失（管理端创建的广告 C 端展示残缺）。
  触发条件: 管理端任何一次广告编辑/新建/上下架操作。
- 修复: ① 前端载荷字段与 `AdvDTO` 对齐（`imageUrls/advOrder/advState/isShow`）；② `adminUpdateAdv` 对 `advState/isShow/advOrder` 改为 null 才跳过（DTO 改用 `Integer` 并去掉 Controller 的 `?: 0` 默认值），仅显式传入时覆盖；③ `linkUrl` 若为需求应落到后端字段（如 `content` 或新增列）。

### BUG-5 [P1] 正方课表 jcd 标准格式 "0102"（第1-2节）被解析成第 102 节，导入课表节次错乱
- 文件/行号: `server/feige-service/src/main/java/com/feige/service/domain/course/service/impl/EduSystemServiceImpl.java:679-693`（parseSection）
- 现有代码片段:
  ```java
  private int[] parseSection(String s) {
      if (!StringUtils.hasText(s)) return new int[]{1, 1};
      String digits = s.replaceAll("[^0-9\\-]", "");   // "0102" → "0102"
      if (digits.contains("-")) { ... }
      Integer v = parseIntSafe(digits);                 // Integer.parseInt("0102") = 102
      int x = v != null ? v : 1;
      return new int[]{x, x};                           // → [102, 102]
  }
  ```
- 问题: 机制: 新版正方 `/kbcx/xskbcx_cxXsKb.html`（本项目 `course-api-path` 默认值即此接口，`application.yml:292`）返回的 `jcd` 是两位一组的节次编码，`"0102"` 表示第 1-2 节、`"01020304"` 表示第 1-4 节。当前实现不含 `-` 时走 `parseIntSafe` 整体解析，`"0102"`→102、`"01020304"`→1020304。触发条件: 用户通过「教务系统导入」导入默认对接格式（新正方）的课表。后果: `sectionStart/sectionEnd` 存入超大非法值，课表页课程出现在不存在的节次上（或被渲染丢弃），导入结果整体不可用；同时与 Excel 导入的节次展示互相矛盾。
- 修复: 按 2 位一组解析 jcd 编码，并兼容既有 "1-2" 文本格式:
  ```java
  private int[] parseSection(String s) {
      if (!StringUtils.hasText(s)) return new int[]{1, 1};
      if (s.contains("-") || s.contains("节")) { /* 保留现有解析 */ }
      String d = s.replaceAll("[^0-9]", "");
      if (d.length() >= 4 && d.length() % 2 == 0) {
          int start = Integer.parseInt(d.substring(0, 2));
          int end   = Integer.parseInt(d.substring(d.length() - 2));
          return new int[]{start, end};
      }
      ...
  }
  ```

### BUG-6 [P2] Excel 课表导入的周次/节次解析缺陷：逗号节次被拼成"56"，离散周次被拉平为首尾区间
- 文件/行号: `server/feige-service/src/main/java/com/feige/service/domain/course/service/impl/CourseImportServiceImpl.java:374-404`（parseWeekRange）、`406-417`（parseSectionRange）
- 现有代码片段:
  ```java
  // parseSectionRange: "5,6节" → 逗号被 strip → "56" → 第56节
  sectionStr = sectionStr.replaceAll("[^0-9\\-]", "");
  // parseWeekRange: "1,3,5,7,9,11,13,15"(单周) → 取首尾 → start=1, end=15
  course.setStartWeek(Integer.parseInt(parts[0]));
  course.setEndWeek(Integer.parseInt(parts[parts.length - 1]));
  ```
- 问题: 机制: ① 节次清洗正则 `[^0-9\-]` 会把逗号一并删除，`"5,6"` 变成 `"56"`，节次被写成 56（触发条件: Excel 节次列填写常见的 "5,6"/“5,6节” 格式）；② 周次列对逗号分隔的离散周（单周/双周列表）只取第一个和最后一个数字，中间不开课的周也被标记为有课；单双周标识（如 "1-16周(单周)" 括号内容被 strip）整体丢失。后果: 导入的课程在不存在的节次/不上课的周展示，提醒功能也会按错误节次推送。
- 修复: 节次清洗保留逗号并按逗号/短横线分段解析（与 `parseWeekRange` 一致处理）；离散周列表至少应展开为区间集合或直接标记解析失败（results 中返回 "skipped"），不能静默拉平为首尾区间。

### BUG-7 [P2] 学校管理员可篡改全局公告：update 会放行 schoolId=0 的公告并把它改挂到自己学校
- 文件/行号:
  - `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/AnnouncementServiceImpl.java:87-122`（updateAnnouncement）、`174-180`（assertSchoolAccess）
  - `server/feige-web/src/main/java/com/feige/web/controller/AnnouncementController.java:87-99`（验证: schoolId 恒取 JWT）
- 现有代码片段:
  ```java
  private void assertSchoolAccess(Announcement a, Integer schoolId) {
      if (schoolId != null && schoolId > 0
              && a.getSchoolId() != null && a.getSchoolId() > 0   // ← 全局公告(0)直接放行
              && !schoolId.equals(a.getSchoolId())) { throw ... }
  }
  // updateAnnouncement: schoolId != null 时无条件 set
  if (announcement.getSchoolId() != null) { wrapper.set(Announcement::getSchoolId, announcement.getSchoolId()); }
  ```
- 问题: 机制: Controller 的 update 总是传 `jwtSchoolId`（学校管理员为正值）→ `assertSchoolAccess` 对全局公告（schoolId=0）不抛异常 → 更新内容被写入，同时 `wrapper.set(schoolId, 本校)` 把公告从"全局"改挂到该管理员学校。触发条件: 任意学校管理员 `PUT /v1/announcement/{全局公告id}`。后果: ① 跨租户内容篡改——A 校管理员可修改所有学校可见的全局公告正文；② 公告归属被静默改写，其他学校从此看不到该公告。
- 修复: `assertSchoolAccess` 对"目标公告为全局(schoolId=0)且当前操作者不是平台级管理员(schoolId 为空/0)"直接拒绝；update 时仅当操作者是平台级管理员才允许变更 `schoolId`。

### BUG-8 [P2] 多个公开/登录分页接口 pageSize 未设上限，可传超大值放大查询
- 文件/行号:
  - `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/AnnouncementServiceImpl.java:44-58`（pagePublished，`GET /v1/announcement/list` 为 permitAll 公开接口，Controller 无上限）
  - `server/feige-service/src/main/java/com/feige/service/domain/rating/service/impl/RatingServiceImpl.java:99-108`（getObjectListPage，`GET /v1/rating/object/list` Controller `page/pageSize` 原样透传，无上限；同类的 `getRatingListPage`/`searchByCourseOrTeacherPage` 都有 100 上限，唯独此方法遗漏）
  - `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/RemindServiceImpl.java:37-43`、`85-92`（pageReminds/pageRemindsByType，Controller 无上限）
  - 另: `OperationManagementServiceImpl.adminPageAdv:68-79`、`AnnouncementServiceImpl.pageAnnouncements:28-42`（仅 admin 可调，风险较低）
- 问题: 机制: `Page<>(page, pageSize)` 直接使用请求参数，`pageSize=1000000` 时生成超大 LIMIT 单次拉取全量行并整页反序列化。触发条件: 匿名（公告）或任意登录用户（评分对象）循环请求。后果: DB 压力放大 / 响应体内存峰值，可被用于低成本资源耗尽。
- 修复: 在各 Service 方法入口统一 `pageSize = Math.min(pageSize, 100); page = Math.max(page, 1);`（与 `getRatingListPage:204-207` 既有写法保持一致）。

### BUG-9 [P2] PageTemplate 保存失败的用户提示为乱码字符串（编码损坏）
- 文件/行号: `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/PageTemplateServiceImpl.java:134`
- 现有代码片段:
  ```java
  if (!this.save(page) || page.getId() == null) {
      throw new BusinessException(ErrorCode.SYSTEM_ERROR, "椤甸潰淇濆瓨澶辫触");
  }
  ```
- 问题: “椤甸潰淇濆瓨澶辫触”是 “页面保存失败” 的 UTF-8/GBK 编码损坏产物。触发条件: 新建页面 `save()` 返回 false 或主键回填失败。后果: 管理端用户看到乱码错误提示，无法理解失败原因。
- 修复: 改为 `throw new BusinessException(ErrorCode.SYSTEM_ERROR, "页面保存失败");`，并建议对三域源文件做一次非 ASCII 字符体检（同文件其余中文正常，说明仅此处曾在错误编码环境下编辑）。

### BUG-10 [P2] 教务系统导入默认配置为 HTTP 明文转发校园教务账密
- 文件/行号:
  - `server/feige-service/src/main/java/com/feige/service/config/EduSystemProperties.java:20-22`（`loginUrl` 默认 `http://jwsys.gdpu.edu.cn/...`）、`41-44`（`passwordEncryptMode` 默认 `none`）
  - `server/feige-service/src/main/java/com/feige/service/domain/course/service/impl/EduSystemServiceImpl.java:404-417`（buildLoginForm 明文分支仅 `log.warn`）
- 现有代码片段:
  ```java
  if (!loginUrl.toLowerCase().startsWith("https://")) {
      log.warn("安全警告: 教务系统使用CAS明文密码模式但登录URL非HTTPS ({}), 密码将在网络中明文传输！...", loginUrl);
  }
  ```
- 问题: 机制: 用户在小程序提交的教务系统密码经 RSA 解密后，服务端以 `none` 模式把**明文密码**通过 HTTP 表单 POST 转发给教务系统；默认 YAML（`application.yml:291` `EDU_SYSTEM_LOGIN_URL:http://...`）与 Java 默认值都不是 HTTPS，仅有运行时告警，不阻断。触发条件: 默认配置直接启用（`EDU_SYSTEM_ENABLED:true` 即默认开启）。后果: 用户教务系统密码在服务端→教务系统链路上明文可截获（中间人/内网抓包），属于对第三方凭据的保护缺失。
- 修复: ① 默认 `passwordEncryptMode=rsa-zhengfang` 并在检测到 RSA 线索时自动切换；② 对非 HTTPS 登录 URL 直接抛 `SERVICE_UNAVAILABLE`（或要求显式配置 `edu-system.allow-insecure=true` 才放行），而非仅告警。

### BUG-11 [P2] /v1/operation/record/list 缺少管理员权限校验，任意登录学生可读取运营操作审计记录
- 文件/行号:
  - `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/OperationManagementServiceImpl.java:49-56`（getOperationRecords，服务层无任何角色约束）
  - `server/feige-web/src/main/java/com/feige/web/controller/OperationController.java:239-250`（验证: 无 `@PreAuthorize`、无 isAdmin 判断）
- 现有代码片段:
  ```java
  @Operation(summary = "获取操作记录")
  @GetMapping("/record/list")        // 无 @PreAuthorize("hasRole('ADMIN')")
  public CommonResult<?> getOperationRecords(...) {
      int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
      return CommonResult.ok(operationManagementService.getOperationRecords(schoolId, page, Math.min(pageSize, 100)));
  }
  ```
- 问题: 机制: 该端点走 `anyRequest().access(publicApiAuthorizationManager)` 的"需登录"分支（无 `@PublicApi`），但没有角色限制。触发条件: 任意普通学生 `GET /v1/operation/record/list`。后果: 可枚举本校 `bbs_operation_record`（operator、target_kind/target_id、change_info、note 等内部运营/封禁审计数据），属于后台运营信息对普通用户泄露。
- 修复: Controller 加 `@PreAuthorize("hasRole('ADMIN')")`（与同文件 infocard/config 管理端点一致）。

### BUG-12 [P2] C 端广告列表不过滤 is_show，管理端“隐藏广告”开关无效
- 文件/行号: `server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/OperationManagementServiceImpl.java:32-42`（getAdvList）
- 现有代码片段:
  ```java
  LambdaQueryWrapper<Advertisement> wrapper = new LambdaQueryWrapper<Advertisement>()
          .eq(Advertisement::getSchoolId, schoolId)
          .eq(Advertisement::getAdvState, 1);   // 仅过滤上线态，无 is_show=1 条件
  ```
- 问题: 机制: `Advertisement.isShow`（`is_show`，"是否显示"）可由管理端写入（`AdminAdvertisementController.AdvDTO.isShow` → `adminUpdateAdv` 无条件 set），但 C 端列表只按 `adv_state=1` 过滤。触发条件: 管理员把广告 `isShow` 置 0 期望隐藏。后果: 广告仍原样下发到 C 端，隐藏开关形同虚设（同类问题也存在于 `InfoCardServiceImpl.listBySchool:24-31`，佐证是系统性遗漏而非有意设计）。另注: `getAdvById`（:44-47）对已下架（adv_state=0）广告也无状态校验，凭 ID 可读取下架广告详情。
- 修复: `getAdvList` 增加 `.eq(Advertisement::getIsShow, 1)`；`getAdvDetail` 增加 `adv_state=1`（或非删除态）校验。

---

## 复核说明（防误报）
- **rate() 裸 SQL 子查询绕过 deleted/status 过滤**: 已核查全仓库，当前不存在任何对 `bbs_user_rating` 的软删除或 status 变更路径（仅测试代码引用），无现实触发条件，按"不报猜测性建议"原则不列入；但新增删除/下架评分功能时须同步修改 `RatingServiceImpl.rate():183-188` 的 AVG/COUNT 子查询。
- **bbs_ratinglike 表是否有 school_id 列**（多租户拦截器会注入）: 仓库内无该表 DDL（遗留导入表），无法证实列缺失，若缺失则点赞功能会当场 SQL 报错（会被立刻发现），不做推测性上报。
- **likeRating/dislikeRating 的 CAS + DuplicateKeyException**: 并发路径闭环正确（唯一约束兜底依赖 DB 键存在，属部署校验项，不列入）。
- **PageTemplateReleaseOutboxWorker**: 已有 ShedLock（`ShedLockConfig` + `@SchedulerLock`）分布式锁，claim/markFailedOrRetry 均为 CAS 更新，lease 机制可自愈，未发现并发重复执行问题。`EduSystemServiceImpl.logActiveSessionCount` 的 `@Scheduled` 无锁但为只读 SCAN 监控，无副作用，不列入。
- **事务失效自查**: 三域 `@Transactional(rollbackFor = Exception.class)` 均为跨 Bean 调用或 public 入口，未发现自调用失效点；`runAfterCommit` 缓存刷新挂在事务同步器上，方向正确。
- **软删除过滤**: `CourseTable`/`Announcement`/`RatingCategory`/`RatingObject`/`UserRating` 均有 `@TableLogic`，MP 自动过滤，未发现手写 SQL 漏加 deleted 条件的场景（rate() 的子查询见上）。
- **SQL 注入**: 三域无 mapper XML、无 `${}` 拼接；`rate()` 的 `{0}` 为 MP 参数化占位符，安全。
- **死代码备注**: `CourseSchedule`/`UserCourseConfig`/`UserCourseRemind`/`RatingStatistics` 四个实体无对应 Mapper/Service 引用，属遗留占位，不构成运行时风险；`NotificationTemplateService` 仅被测试引用。

## 已覆盖文件清单
**operation（34）**: entity/Advertisement.java, Announcement.java, OperationRecord.java, PageTemplate.java, PageTemplateReleaseOutbox.java, PageTemplateRevision.java, PopupNoRemind.java, Remind.java; mapper/AdvertisementMapper.java, AnnouncementMapper.java, OperationRecordMapper.java, PageTemplateMapper.java, PageTemplateReleaseOutboxMapper.java, PageTemplateRevisionMapper.java, PopupNoRemindMapper.java, RemindMapper.java; service/AnnouncementService.java, NotificationTemplateService.java, OperationManagementService.java, PageTemplateDraftCommand.java, PageTemplateDraftResult.java, PageTemplatePublishCommand.java, PageTemplateReleaseResult.java, PageTemplateRollbackCommand.java, PageTemplateService.java, PopupNoRemindService.java, RemindService.java; service/impl/AnnouncementServiceImpl.java, OperationManagementServiceImpl.java, PageTemplateReleaseOutboxWorker.java, PageTemplateServiceImpl.java, PopupNoRemindServiceImpl.java, RemindServiceImpl.java; package-info.java

**rating（10）**: entity/RatingCategory.java, RatingLike.java, RatingObject.java, RatingStatistics.java; mapper/RatingCategoryMapper.java, RatingLikeMapper.java, RatingObjectMapper.java; service/RatingService.java; service/impl/RatingServiceImpl.java; package-info.java

**course（13）**: entity/CourseSchedule.java, CourseTable.java, UserCourseConfig.java, UserCourseRemind.java; mapper/CourseTableMapper.java; service/CourseImportService.java, CourseTableService.java, EduSystemService.java; service/impl/CourseImportServiceImpl.java, CourseTableServiceImpl.java, EduSystemServiceImpl.java; util/ZhengfangRsaEncryptor.java; package-info.java

**验证中读取的关联文件（非审查对象，用于自证）**: RatingController.java, OperationController.java, AdminAdvertisementController.java, AnnouncementController.java, RemindController.java, CourseImportController.java, EduSystemController.java, PageBuilderController.java, MiniAppController.java, CommonApiController.java, SecurityConfig.java, MybatisPlusConfig.java, SecurityUtils.java, UserRating.java, UserRatingServiceImpl.java, InfoCardServiceImpl.java, EduSystemProperties.java, application.yml, docker/mysql/init/05_announcement_migration.sql, 03_page_builder_migration.sql, db/migration/V3/V6/V20/V26/U6, apps/admin（ad-manage.vue, api/modules.ts）
