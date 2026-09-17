package com.feige.web.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import com.feige.common.utils.IdUtils;
import java.io.IOException;

/**
 * MDC 璇锋眰涓婁笅鏂囪繃婊ゅ櫒
 * 涓烘瘡涓姹傛敞鍏?requestId / traceId锛堟棩蹇楀叧鑱?ID锛夛紝渚夸簬鍏ㄩ摼璺拷韪€?
 * logback-spring.xml 鐨?pattern 涓娇鐢?[%X{requestId:-}] / [%X{traceId:-}] 璇诲彇姝ゅ€笺€?
 *
 * BUG-P3-4淇: 鏂板 traceId 閾捐矾杩借釜鏀寔:
 *   - 浼樺厛浠庝笂娓?X-Trace-Id 璇锋眰澶磋幏鍙栵紙鏀寔鍒嗗竷寮忛摼璺拷韪級
 *   - 鑻ユ棤鍒欑敓鎴愭柊鐨?traceId
 *   - 鍐欏叆 MDC + 鍝嶅簲澶?X-Trace-Id锛屾柟渚垮墠绔?璋冪敤鏂规帓鏌?
 *
 * 鎵ц椤哄簭锛氭渶楂樹紭鍏堢骇锛岀‘淇濆湪鎵€鏈変笟鍔℃棩蹇椾箣鍓嶆敞鍏?MDC
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MdcRequestFilter extends OncePerRequestFilter {

    private static final String MDC_REQUEST_ID = "requestId";
    private static final String MDC_TRACE_ID = "traceId";
    private static final String MDC_USER_ID = "userId";
    private static final String HEADER_REQUEST_ID = "X-Request-Id";
    private static final String HEADER_TRACE_ID = "X-Trace-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            // 1. requestId: 浼樺厛浠庤姹傚ご鑾峰彇锛堟敮鎸佷笂娓搁摼璺拷韪級锛屽惁鍒欑敓鎴?
            String requestId = request.getHeader(HEADER_REQUEST_ID);
            if (!StringUtils.hasText(requestId)) {
                requestId = IdUtils.generateOrderedId().substring(0, 16);
            }
            MDC.put(MDC_REQUEST_ID, requestId);
            response.setHeader(HEADER_REQUEST_ID, requestId);

            // 2. BUG-P3-4: traceId: 浼樺厛浠庝笂娓?X-Trace-Id 鑾峰彇锛堝垎甯冨紡閾捐矾杩借釜锛夛紝
            //    鍚﹀垯涓?requestId 鍏辩敤锛堝崟浣撴灦鏋勪笅涓よ€呬竴鑷达紝绠€鍖栨帓鏌ワ級
            String traceId = request.getHeader(HEADER_TRACE_ID);
            if (!StringUtils.hasText(traceId)) {
                traceId = requestId;
            }
            MDC.put(MDC_TRACE_ID, traceId);
            response.setHeader(HEADER_TRACE_ID, traceId);

            // userId 鐢?JwtAuthenticationFilter 鍦ㄨ璇佹垚鍔熷悗娉ㄥ叆 MDC
            filterChain.doFilter(request, response);
        } finally {
            // 蹇呴』娓呯悊锛岄槻姝㈢嚎绋嬫睜澶嶇敤瀵艰嚧 MDC 娉勬紡
            MDC.remove(MDC_REQUEST_ID);
            MDC.remove(MDC_TRACE_ID);
            MDC.remove(MDC_USER_ID);
        }
    }
}
