package com.feige.web.util;

/** Request attribute parsing shared by authentication and controller layers. */
public final class RequestAttributes {

    private RequestAttributes() {
    }

    /**
     * Authentication filters may expose numeric claims as Long, Integer, or
     * String depending on the provider. Invalid values are treated as absent.
     */
    public static Long schoolId(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String string && !string.isBlank()) {
            try {
                return Long.parseLong(string.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    public static Integer schoolIdInt(Object value) {
        Long id = schoolId(value);
        return id == null || id < Integer.MIN_VALUE || id > Integer.MAX_VALUE ? null : id.intValue();
    }

    public static int schoolIdOrZero(Object value) {
        Integer id = schoolIdInt(value);
        return id == null ? 0 : id;
    }
}
