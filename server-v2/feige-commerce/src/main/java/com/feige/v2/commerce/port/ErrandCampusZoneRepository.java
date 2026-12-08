package com.feige.v2.commerce.port;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.MinuteOfDayWindow;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 校园服务区域仓储端口（6.1）。
 *
 * <p>一行一个"（租户, 校园, 区域名）"；{@code campusId} 与 {@code errand_order.campus_id}
 * 同一标识空间（{@link PublicId}）——接单闸按订单校园直取行，不经任何数值换算。
 * UNIQUE {@code uk_zone (tenant_id, campus_id, name)} 是"同校同区不重名"的落库裁决——
 * insert 冲突按 false 返回，语义由服务层翻译成 CONFLICT。配置改动走 {@code row_version} CAS：
 * 两个管理员同时改同一条区域，后写者拿到 0 行 → CONFLICT，而不是悄悄覆盖先写者的时段。
 * {@code findByCampus} 是接单闸（{@code assertServiceableAt}）的唯一读路径，谓词必须带 tenant_id。
 */
public interface ErrandCampusZoneRepository {

    /** false = (tenant_id, campus_id, name) 唯一键冲突（同名区域已存在，含并发创建）。 */
    boolean insert(ZoneRow row);

    /** CAS：区域配置推进；影响行数为 0 表示已被并发修改，调用方翻译成 CONFLICT。 */
    boolean compareAndSet(ZoneRow next, long expectRowVersion);

    Optional<ZoneRow> find(long tenantId, PublicId id);

    /**
     * 一个校园的全部区域行（含 {@code serviceable=0} 的停用行——无区域时为兼容不限制，
     * 有区域但全部停用时必须阻断，管理端也要能看到两者差别）。
     */
    List<ZoneRow> findByCampus(long tenantId, PublicId campusId);

    /** 后台时区切换预览需要的本校全部区域事实；实现必须在 SQL 中带租户谓词。 */
    List<ZoneRow> findAllByTenant(long tenantId, int limit);

    /**
     * 管理端区域列表翻页：{@code campusId=null} = 本租户全部校园；按 {@code (campus_id, id)}
     * 升序 keyset，游标是本页最后一条的 {@code <campusId>|<id>}。
     */
    CursorPage<ZoneRow> page(long tenantId, PublicId campusId, String cursor, int limit);

    /**
     * 本租户是否存在指定名字的区域行（P3-29：骑手 {@code allowed_zone} 写入前的存在性校验）。
     *
     * <p>必须是 SQL 里的 {@code EXISTS} 谓词，<b>不能</b>用 {@link #page} 取第一页再比名字：
     * 分页有上限，第一页没有目标名字不等于全租户没有——那会让"配置一个已存在的区域"被 400 拒掉，
     * 而运维看到的错误信息与事实相反。
     */
    boolean existsByName(long tenantId, String name);

    /** 区域行（与表列一一对应）。 */
    record ZoneRow(PublicId id, long tenantId, PublicId campusId, String name, int openMinute, int closeMinute,
                   boolean serviceable, PublicId createdBy, Instant createdAt, Instant updatedAt,
                   long rowVersion) {

        public ZoneRow {
            id = Objects.requireNonNull(id, "id");
            Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "服务区域行缺少租户归属");
            campusId = Objects.requireNonNull(campusId, "campusId");
            // requireText 已 trim：长度按 trim 后口径与列宽 VARCHAR(64) 对齐
            name = Invariant.requireText(name, ErrorCode.VALIDATION_FAILED, "区域名必填且长度必须落在 1~64");
            Invariant.check(name.length() <= 64, ErrorCode.VALIDATION_FAILED, "区域名长度必须落在 1~64");
            Invariant.check(openMinute >= 0 && openMinute <= 1439, ErrorCode.VALIDATION_FAILED,
                    "openMinute 必须落在 0~1439（当日分钟），收到 " + openMinute);
            Invariant.check(closeMinute >= 0 && closeMinute <= 1439, ErrorCode.VALIDATION_FAILED,
                    "closeMinute 必须落在 0~1439（当日分钟），收到 " + closeMinute);
            createdBy = Objects.requireNonNull(createdBy, "createdBy");
        }

        /**
         * 该时刻是否落在开放时段内（close &lt; open 视为跨零点，open == close 为零宽窗口）。
         *
         * <p>P3-29：判定委托给 {@link MinuteOfDayWindow}——这把尺子同时被骑手可服务时段门使用，
         * 两处语义必须同源，否则同一个"22:00–06:00"在校园门是夜班、在骑手门是永关。
         */
        public boolean coversMinuteOfDay(LocalTime at) {
            return new MinuteOfDayWindow(openMinute, closeMinute).covers(at);
        }
    }
}
