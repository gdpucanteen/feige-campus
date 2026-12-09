package com.feige.v2.platform.port;

@FunctionalInterface
public interface SecondhandFeedbackSlaProbe {
    OverdueCounts countOverdue();

    record OverdueCounts(long response, long resolution) { }
}
