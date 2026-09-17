package fixtures.primitivenull;

/**
 * check-primitive-null fixture: 继承字段盲区。
 * message 字段实际继承自 RuntimeException（Throwable），本文件声明不到
 * → 脚本查不到字段声明应跳过（宁漏勿误），不得误报。
 */
public class FixtureBizException extends RuntimeException {
    public FixtureBizException(String message) {
        super(message);
    }
}
