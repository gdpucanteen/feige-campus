package fixtures.primitivenull;

/**
 * check-primitive-null fixture: 目标字段类。
 * 仅供 scripts/__tests__/check-primitive-null.spec.mjs 做正则扫描，不参与编译
 * （基本类型与 null 比较在 Java 中不合法，fixture 故意不放在 server/ 下）。
 */
public class FixtureItem {
    private int stock;
    private long expiresAt;
    private Integer viewCount;
    private String label;

    public int getStock() { return stock; }
    public long getExpiresAt() { return expiresAt; }
    public Integer getViewCount() { return viewCount; }
    public String getLabel() { return label; }
}
