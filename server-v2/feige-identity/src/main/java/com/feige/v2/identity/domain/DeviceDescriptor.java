package com.feige.v2.identity.domain;

import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 设备描述符：{@code deviceId} 由客户端生成，{@code fingerprintHash} 是设备指纹的不可逆散列。
 *
 * <p>refresh 轮换时比对指纹散列：明文离开原设备（被同步、被剪贴板带走、被中间人拿到）时指纹会变化，
 * 此时按重放处理并撤销整条会话族，而不是只拒绝这一次请求。
 *
 * <p>原始设备指纹不落库（可跨 app 追踪用户），因此 domain 只接受散列；调用方在 web/infra 完成转换。
 */
public record DeviceDescriptor(String deviceId, String fingerprintHash, String label) {

    public DeviceDescriptor {
        DomainGuard.requireMaxLength(deviceId, 128, ErrorCode.VALIDATION_FAILED, "设备标识");
        DomainGuard.requireText(fingerprintHash, ErrorCode.VALIDATION_FAILED, "设备指纹散列");
        if (deviceId.trim().isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("设备标识不得为空白");
        }
        label = label == null ? null : (label.length() > 64 ? label.substring(0, 64) : label.trim());
        deviceId = deviceId.trim();
    }

    public boolean sameDevice(DeviceDescriptor other) {
        Objects.requireNonNull(other, "other");
        return deviceId.equals(other.deviceId) && fingerprintHash.equals(other.fingerprintHash);
    }

    @Override
    public String toString() {
        return "DeviceDescriptor{" + deviceId + ", fingerprint=***, label=" + label + '}';
    }
}
