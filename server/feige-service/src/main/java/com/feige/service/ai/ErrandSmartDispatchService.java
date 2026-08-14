package com.feige.service.ai;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.geo.*;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.io.Serializable;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 跑腿智能调度服务
 * <p>
 * 综合骑手位置、评分、当前订单量、天气等因素进行智能派单
 * </p>
 */
@Slf4j
@Service
public class ErrandSmartDispatchService {

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;

    private static final String RIDER_LOCATION_KEY = "feige:rider:location";  // Geo
    private static final String RIDER_SCORE_KEY = "feige:rider:score:";        // Hash per riderId
    private static final String RIDER_ORDER_COUNT_KEY = "feige:rider:orders:"; // 当前订单数 per schoolId
    private static final String RIDER_INFO_KEY = "feige:rider:info:";          // Hash: riderId -> {name, schoolId}
    private static final double DEFAULT_RADIUS_KM = 3.0;
    private static final int MAX_ACTIVE_ORDERS = 3;

    /**
     * 智能派单
     */
    public DispatchResult dispatch(ErrandDispatchRequest request) {
        log.info("智能派单: orderId={} schoolId={}", request.getOrderId(), request.getSchoolId());

        // 1. 获取候选骑手 (地理位置 + 空闲状态)
        List<RiderCandidate> candidates = findNearbyRiders(
            request.getSchoolId(),
            request.getPickupLat(),
            request.getPickupLng(),
            DEFAULT_RADIUS_KM
        );

        if (candidates.isEmpty()) {
            log.warn("无可用骑手: orderId={}", request.getOrderId());
            return DispatchResult.builder()
                .success(false)
                .reason("附近无可用骑手，请稍后重试")
                .build();
        }

        // 2. AI 评估最优骑手
        RiderCandidate bestRider = evaluateBestRider(candidates, request);

        // 3. 返回派单结果
        return DispatchResult.builder()
            .success(true)
            .riderId(bestRider.getRiderId())
            .riderName(bestRider.getRiderName())
            .reason(bestRider.getReason())
            .estimatedTime(bestRider.getEstimatedTime())
            .build();
    }

    /**
     * 查找附近骑手 — 使用 Redis GEO 搜索
     */
    private List<RiderCandidate> findNearbyRiders(Integer schoolId, Double lat, Double lng, Double radiusKm) {
        try {
            // 使用 Redis GEO 搜索附近骑手
            Point center = new Point(lng, lat); // Redis GEO: (longitude, latitude)
            Distance radius = new Distance(radiusKm, Metrics.KILOMETERS);
            Circle searchArea = new Circle(center, radius);

            // GEORADIUS: 查找范围内的骑手, 带距离
            GeoResults<RedisGeoCommands.GeoLocation<Object>> results =
                redisTemplate.opsForGeo().radius(RIDER_LOCATION_KEY, searchArea,
                    RedisGeoCommands.GeoRadiusCommandArgs.newGeoRadiusArgs()
                        .includeDistance()
                        .sortAscending()
                        .limit(20));

            if (results == null || results.getContent().isEmpty()) {
                log.debug("Redis GEO 搜索无结果: schoolId={} lat={} lng={}", schoolId, lat, lng);
                return Collections.emptyList();
            }

            List<RiderCandidate> candidates = new ArrayList<>();
            for (GeoResult<RedisGeoCommands.GeoLocation<Object>> result : results.getContent()) {
                Object riderIdObj = result.getContent().getName();
                if (riderIdObj == null) continue;

                String riderId = riderIdObj.toString();
                double distanceMeters = result.getDistance().getValue() * 1000; // km → m

                // 获取骑手评分
                Double rating = getRiderRating(riderId);
                // 获取当前订单数
                Integer activeOrders = getRiderActiveOrders(schoolId, riderId);
                // 获取骑手姓名
                String riderName = getRiderName(riderId);

                // 过滤: 订单数已达上限的骑手跳过
                if (activeOrders >= MAX_ACTIVE_ORDERS) continue;

                candidates.add(RiderCandidate.builder()
                    .riderId(riderId)
                    .riderName(riderName)
                    .rating(rating)
                    .distance(distanceMeters)
                    .activeOrders(activeOrders)
                    .build());
            }

            log.debug("找到 {} 名候选骑手: schoolId={}", candidates.size(), schoolId);
            return candidates;

        } catch (Exception e) {
            log.warn("查找附近骑手失败: schoolId={} | error={}", schoolId, e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 获取骑手评分 (Redis Hash, 默认 5.0)
     */
    private Double getRiderRating(String riderId) {
        try {
            Object score = redisTemplate.opsForHash().get(RIDER_SCORE_KEY + riderId, "rating");
            return score != null ? Double.parseDouble(score.toString()) : 5.0;
        } catch (Exception e) {
            log.warn("获取骑手评分失败: riderId={}", riderId);
            return 5.0;
        }
    }

    /**
     * 获取骑手当前订单数 (Redis, 默认 0)
     */
    private Integer getRiderActiveOrders(Integer schoolId, String riderId) {
        try {
            Object count = redisTemplate.opsForHash().get(RIDER_ORDER_COUNT_KEY + schoolId, riderId);
            return count != null ? Integer.parseInt(count.toString()) : 0;
        } catch (Exception e) {
            log.warn("获取骑手订单数失败: riderId={}", riderId);
            return 0;
        }
    }

    /**
     * 获取骑手姓名 (Redis Hash, 默认 "骑手")
     */
    private String getRiderName(String riderId) {
        try {
            Object name = redisTemplate.opsForHash().get(RIDER_INFO_KEY + riderId, "name");
            return name != null ? name.toString() : "骑手" + riderId;
        } catch (Exception e) {
            return "骑手" + riderId;
        }
    }

    /**
     * 评估最优骑手
     * <p>
     * 评分公式:
     * score = ratingScore * 0.4 + distanceScore * 0.3 + loadScore * 0.2 + weatherScore * 0.1
     * </p>
     */
    private RiderCandidate evaluateBestRider(List<RiderCandidate> candidates, ErrandDispatchRequest request) {
        for (RiderCandidate rider : candidates) {
            // 评分维度计算 (均 clamp 到 0~1 防止负值)
            double ratingScore = Math.max(0, rider.getRating() / 5.0);  // 0~1
            double distanceScore = Math.max(0, 1.0 - (rider.getDistance() / (DEFAULT_RADIUS_KM * 1000))); // 距离越近分越高
            double loadScore = Math.max(0, 1.0 - ((double) rider.getActiveOrders() / MAX_ACTIVE_ORDERS)); // 订单越少分越高
            double weatherScore = getWeatherScore(request.getSchoolId());

            double totalScore = ratingScore * 0.4 + distanceScore * 0.3 + loadScore * 0.2 + weatherScore * 0.1;
            rider.setTotalScore(totalScore);

            // 预估时间 = 距离 / 平均速度(20km/h) * 60 + 取餐时间(10min)
            double estimatedMinutes = (rider.getDistance() / 1000.0) / 20.0 * 60 + 10;
            rider.setEstimatedTime((int) Math.ceil(estimatedMinutes));

            rider.setReason(String.format("评分%.1f+距离%.0fm+订单%d",
                rider.getRating(), rider.getDistance(), rider.getActiveOrders()));
        }

        // 返回评分最高的骑手
        return candidates.stream()
            .max(Comparator.comparingDouble(RiderCandidate::getTotalScore))
            .orElseThrow();
    }

    /**
     * 天气评分 — 恶劣天气降低所有骑手评分 (暂返回 1.0, 后续接入天气 API)
     */
    private double getWeatherScore(Integer schoolId) {
        // 恶劣天气 (暴雨/大雪) 降为 0.5; 正常天气 1.0
        // TODO: 接入天气 API 后根据实际天气调整
        return 1.0;
    }

    // ===== 内部类 =====

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ErrandDispatchRequest implements Serializable {
        private String orderId;
        private Integer schoolId;
        private Double pickupLat;
        private Double pickupLng;
        private Double deliveryLat;
        private Double deliveryLng;
        private String description;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DispatchResult implements Serializable {
        private boolean success;
        private String riderId;
        private String riderName;
        private String reason;
        private Integer estimatedTime; // 预估送达时间 (分钟)
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RiderCandidate implements Serializable {
        private String riderId;
        private String riderName;
        private Double rating;        // 评分 0~5
        private Double distance;      // 距离 (米)
        private Integer activeOrders; // 当前订单数
        private Double totalScore;    // 综合评分
        private Integer estimatedTime;// 预估时间
        private String reason;        // 选中原因
    }
}
