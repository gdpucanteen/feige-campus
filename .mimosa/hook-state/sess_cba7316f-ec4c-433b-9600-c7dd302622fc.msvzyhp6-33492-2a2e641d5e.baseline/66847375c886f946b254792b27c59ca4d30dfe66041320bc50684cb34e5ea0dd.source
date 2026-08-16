package com.feige.common.result;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.Data;
import java.io.Serializable;
import java.util.List;

/**
 * 分页结果封装
 */
@Data
public class PageResult<T> implements Serializable {

    private List<T> list;
    private long total;
    private long page;
    private long pageSize;
    private boolean hasMore;

    public static <T> PageResult<T> of(List<T> list, long total, long page, long pageSize) {
        PageResult<T> result = new PageResult<>();
        result.setList(list);
        result.setTotal(total);
        result.setPage(page);
        result.setPageSize(pageSize);
        result.setHasMore(page * pageSize < total);
        return result;
    }

    public static <T> PageResult<T> from(Page<T> page) {
        return of(page.getRecords(), page.getTotal(), page.getCurrent(), page.getSize());
    }

    public static <T> PageResult<T> empty(long page, long pageSize) {
        return of(List.of(), 0, page, pageSize);
    }
}
