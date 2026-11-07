package fixture;

/**
 * R3/R4 的坏夹具：三条都该被抓到。
 * 1) 直接拿截断文案分类；2) 先赋给局部变量再分类（两步形状，本仓 board/feedback 原样）；
 * 3) conflictsOn 比对的键名在迁移里不存在。最后一条是合规写法，只用来核对分母。
 */
class BadKeyClassify {

    private static final String UK_GHOST = "uk_ghost";

    boolean insert(RuntimeException ex) {
        if (duplicateKeyDetail(ex).contains("uk_widget")) {
            return false;
        }
        String detail = MoneyValues.duplicateKeyDetail(ex);
        if (detail != null && detail.contains("uk_widget")) {
            return false;
        }
        if (DuplicateKeys.conflictsOn(ex, UK_GHOST)) {
            return false;
        }
        return DuplicateKeys.conflictsOn(ex, "uk_widget");
    }
}
