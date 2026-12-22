package io.github.khopland.budstikke.loadtest;

import java.util.Arrays;

/** Durations in nanoseconds, kept in full so percentiles are exact. */
final class Samples {
    private long[] values = new long[1024];
    private int size;

    synchronized void add(long nanos) {
        if (size == values.length) values = Arrays.copyOf(values, size * 2);
        values[size++] = nanos;
    }

    synchronized int size() { return size; }

    synchronized double percentileMillis(double percentile) {
        if (size == 0) return 0;
        var sorted = Arrays.copyOf(values, size);
        Arrays.sort(sorted);
        return sorted[Math.max(0, (int) Math.ceil(percentile / 100 * size) - 1)] / 1e6;
    }

    @Override
    public String toString() {
        return "p50 %.1f ms, p95 %.1f ms, p99 %.1f ms, max %.1f ms (n=%d)".formatted(
            percentileMillis(50), percentileMillis(95), percentileMillis(99), percentileMillis(100), size());
    }
}
