package fixture;

/**
 * R3/R4 的好夹具：分类只走 DuplicateKeys.conflictsOn（裸键名相等），
 * duplicateKeyDetail 的截断文案仅用于给人看的报错信息。
 */
class GoodKeyClassify {

    private static final String UK_WIDGET = "uk_widget";

    boolean insert(RuntimeException ex) {
        if (DuplicateKeys.conflictsOn(ex, UK_WIDGET)) {
            return false;
        }
        if (DuplicateKeys.conflictsOn(ex, "PRIMARY")) {
            return false;
        }
        throw new IllegalStateException("id 冲突: " + duplicateKeyDetail(ex));
    }

    /** 端口层转发（Values 门面的写法）：键名由调用方给，本文件没有可比对的常量，不算判定点。 */
    static boolean conflictsOnDelegate(RuntimeException failure, String indexName) {
        return DuplicateKeys.conflictsOn(failure, indexName);
    }
}
