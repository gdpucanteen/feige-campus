package com.feige.common.result;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 结果封装类综合单元测试
 * 覆盖: CommonResult + ErrorCode + PageResult
 */
@Tag("unit")
class ResultTest {

    @Nested
    @DisplayName("CommonResult 统一响应结果")
    class CommonResultTest {

        @Test
        @DisplayName("ok-无数据返回code=200和success消息")
        void ok_noData_code200() {
            CommonResult<Void> result = CommonResult.ok();
            assertEquals(200, result.getCode());
            assertEquals("success", result.getMessage());
            assertNull(result.getData());
            assertTrue(result.isSuccess());
        }

        @Test
        @DisplayName("ok-带数据返回正确data")
        void ok_withData_correctData() {
            CommonResult<String> result = CommonResult.ok("hello");
            assertEquals(200, result.getCode());
            assertEquals("hello", result.getData());
            assertTrue(result.isSuccess());
        }

        @Test
        @DisplayName("ok-带数据和自定义消息")
        void ok_withDataAndMessage_correctBoth() {
            CommonResult<String> result = CommonResult.ok("data", "操作成功");
            assertEquals(200, result.getCode());
            assertEquals("data", result.getData());
            assertEquals("操作成功", result.getMessage());
        }

        @Test
        @DisplayName("fail-code+message正确设置")
        void fail_codeAndMessage_correct() {
            CommonResult<Void> result = CommonResult.fail(404, "资源不存在");
            assertEquals(404, result.getCode());
            assertEquals("资源不存在", result.getMessage());
            assertFalse(result.isSuccess());
        }

        @Test
        @DisplayName("fail-ErrorCode参数正确转换")
        void fail_errorCode_correctConversion() {
            CommonResult<Void> result = CommonResult.fail(ErrorCode.NOT_FOUND);
            assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
            assertEquals(ErrorCode.NOT_FOUND.getMessage(), result.getMessage());
        }

        @Test
        @DisplayName("fail-ErrorCode+自定义消息")
        void fail_errorCodeAndMessage_correct() {
            CommonResult<Void> result = CommonResult.fail(ErrorCode.VALIDATION_ERROR, "name不能为空");
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), result.getCode());
            assertEquals("name不能为空", result.getMessage());
        }

        @Test
        @DisplayName("isSuccess-200返回true,其他返回false")
        void isSuccess_correctLogic() {
            assertTrue(CommonResult.ok().isSuccess());
            assertFalse(CommonResult.fail(400, "bad").isSuccess());
            assertFalse(CommonResult.fail(500, "error").isSuccess());
        }

        @Test
        @DisplayName("timestamp-创建时自动设置")
        void timestamp_autoSet() {
            long before = System.currentTimeMillis();
            CommonResult<Void> result = CommonResult.ok();
            long after = System.currentTimeMillis();
            assertTrue(result.getTimestamp() >= before);
            assertTrue(result.getTimestamp() <= after);
        }
    }

    @Nested
    @DisplayName("ErrorCode 错误码枚举")
    class ErrorCodeTest {

        @Test
        @DisplayName("fromCode-已知code返回正确枚举")
        void fromCode_knownCode_correctEnum() {
            assertEquals(ErrorCode.SUCCESS, ErrorCode.fromCode(200));
            assertEquals(ErrorCode.NOT_FOUND, ErrorCode.fromCode(404));
            assertEquals(ErrorCode.USER_NOT_FOUND, ErrorCode.fromCode(10001));
            assertEquals(ErrorCode.CONTENT_NOT_FOUND, ErrorCode.fromCode(20001));
            assertEquals(ErrorCode.VALIDATION_ERROR, ErrorCode.fromCode(80001));
        }

        @Test
        @DisplayName("BUG-3修复-错误码全局唯一，409仅对应CONFLICT，40901对应CONCURRENT_UPDATE_FAILED")
        void errorCode_noDuplicateCodes() {
            // 历史 BUG: CONFLICT 与 CONCURRENT_UPDATE_FAILED 均为 409，
            // fromCode 线性扫描永远命中 CONFLICT，并发冲突文案被顶替
            assertEquals(ErrorCode.CONFLICT, ErrorCode.fromCode(409));
            assertEquals(ErrorCode.CONCURRENT_UPDATE_FAILED, ErrorCode.fromCode(40901));
            assertEquals(40901, ErrorCode.CONCURRENT_UPDATE_FAILED.getCode());

            // 守护: 所有枚举 code 不得重复
            long distinctCodes = Arrays.stream(ErrorCode.values()).mapToInt(ErrorCode::getCode).distinct().count();
            assertEquals(ErrorCode.values().length, distinctCodes);
        }

        @Test
        @DisplayName("fromCode-未知code兜底为SYSTEM_ERROR")
        void fromCode_unknownCode_returnsSystemError() {
            assertEquals(ErrorCode.SYSTEM_ERROR, ErrorCode.fromCode(99999));
            assertEquals(ErrorCode.SYSTEM_ERROR, ErrorCode.fromCode(-1));
        }

        @Test
        @DisplayName("getCode-返回正确的code值")
        void getCode_correctValues() {
            assertEquals(200, ErrorCode.SUCCESS.getCode());
            assertEquals(404, ErrorCode.NOT_FOUND.getCode());
            assertEquals(500, ErrorCode.SYSTEM_ERROR.getCode());
        }

        @Test
        @DisplayName("getMessage-返回正确的message")
        void getMessage_correctValues() {
            assertEquals("成功", ErrorCode.SUCCESS.getMessage());
            assertEquals("资源不存在", ErrorCode.NOT_FOUND.getMessage());
            assertEquals("系统内部错误", ErrorCode.SYSTEM_ERROR.getMessage());
        }

        @Test
        @DisplayName("getMessageKey-返回正确的messageKey")
        void getMessageKey_correctValues() {
            assertEquals("common.success", ErrorCode.SUCCESS.getMessageKey());
            assertEquals("common.not_found", ErrorCode.NOT_FOUND.getMessageKey());
            assertEquals("common.system_error", ErrorCode.SYSTEM_ERROR.getMessageKey());
            assertEquals("user.not_found", ErrorCode.USER_NOT_FOUND.getMessageKey());
        }
    }

    @Nested
    @DisplayName("PageResult 分页结果封装")
    class PageResultTest {

        @Test
        @DisplayName("of-正确设置所有字段")
        void of_correctFields() {
            List<String> list = Arrays.asList("a", "b", "c");
            PageResult<String> result = PageResult.of(list, 100, 1, 10);

            assertEquals(list, result.getList());
            assertEquals(100, result.getTotal());
            assertEquals(1, result.getPage());
            assertEquals(10, result.getPageSize());
            assertTrue(result.isHasMore());
        }

        @Test
        @DisplayName("of-最后一页hasMore=false")
        void of_lastPage_hasMoreFalse() {
            List<String> list = Arrays.asList("a");
            PageResult<String> result = PageResult.of(list, 10, 10, 1);

            assertFalse(result.isHasMore());
        }

        @Test
        @DisplayName("of-恰好满页hasMore=true")
        void o_exactFullPage_hasMoreTrue() {
            List<String> list = Arrays.asList("a", "b");
            PageResult<String> result = PageResult.of(list, 20, 1, 10);

            // page * pageSize = 1 * 10 = 10 < 20 → hasMore = true
            assertTrue(result.isHasMore());
        }

        @Test
        @DisplayName("empty-返回空列表和total=0")
        void empty_correctValues() {
            PageResult<String> result = PageResult.empty(1, 10);

            assertTrue(result.getList().isEmpty());
            assertEquals(0, result.getTotal());
            assertEquals(1, result.getPage());
            assertEquals(10, result.getPageSize());
            assertFalse(result.isHasMore());
        }

        @Test
        @DisplayName("from-从MyBatis-Plus Page转换")
        void from_mybatisPage_correctConversion() {
            Page<String> page = new Page<>(2, 5);
            page.setTotal(15);
            page.setRecords(Arrays.asList("c", "d"));

            PageResult<String> result = PageResult.from(page);
            assertEquals(15, result.getTotal());
            assertEquals(2, result.getPage());
            assertEquals(5, result.getPageSize());
            assertTrue(result.isHasMore());
            assertEquals(2, result.getList().size());
        }
    }
}
