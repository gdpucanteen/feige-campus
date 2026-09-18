package com.feige.v2.platform.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * 病毒扫描端口。异步扫描器无法即时给出结论时必须返回 {@link Verdict#PENDING}，
 * 由媒体侧把对象置为隔离态并投递复检任务；扫描器不可用属于基础设施故障，抛异常表达。
 */
public interface VirusScanGateway {

    Verdict scan(PublicId mediaId, byte[] payload);

    enum Verdict {
        /** 干净，可进入审核流转 */
        CLEAN,
        /** 命中特征库，必须隔离并拒绝分发 */
        INFECTED,
        /** 引擎异步处理中，对象保持隔离直到复检结论 */
        PENDING
    }

    /** 扫描引擎不可用：调用方按"未完成扫描"处理，不得当作干净放行。 */
    class ScannerUnavailableException extends RuntimeException {
        public ScannerUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
