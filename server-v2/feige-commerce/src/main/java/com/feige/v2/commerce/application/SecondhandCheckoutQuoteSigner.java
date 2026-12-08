package com.feige.v2.commerce.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

import com.feige.v2.kernel.crypto.HmacSha256;

/** Signs the checkout facts and deadline while retaining the 64-hex checkout contract. */
public final class SecondhandCheckoutQuoteSigner {
    private static final HexFormat HEX = HexFormat.of();
    private static final int DEADLINE_LENGTH = 16;
    private static final int TOKEN_LENGTH = 64;
    private static final int SIGNATURE_BYTES = 24;
    private final HmacSha256 hmac;

    public SecondhandCheckoutQuoteSigner(byte[] secret) {
        if (secret.length < 32) throw new IllegalArgumentException("Checkout signing requires a 32-byte key");
        this.hmac = new HmacSha256(secret);
    }

    String sign(String facts, Instant expiresAt) {
        String deadline = HEX.toHexDigits(expiresAt.getEpochSecond());
        return deadline + signature(deadline, facts);
    }

    boolean valid(String token, String facts, Instant now) {
        if (token.length() != TOKEN_LENGTH) return false;
        long expiresAt;
        try {
            expiresAt = Long.parseLong(token, 0, DEADLINE_LENGTH, 16);
        } catch (NumberFormatException ex) {
            return false;
        }
        if (now.getEpochSecond() >= expiresAt) return false;
        String deadline = token.substring(0, DEADLINE_LENGTH);
        String expected = deadline + signature(deadline, facts);
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                token.getBytes(StandardCharsets.US_ASCII));
    }

    private String signature(String deadline, String facts) {
        byte[] digest = hmac.sign(("feige:v2:secondhand-checkout:" + deadline + ":" + facts)
                .getBytes(StandardCharsets.US_ASCII));
        return HEX.formatHex(digest, 0, SIGNATURE_BYTES);
    }
}
