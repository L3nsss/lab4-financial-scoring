package ua.kpi.comsys.vthreads;

import java.util.Arrays;
import java.util.Locale;

/** Measurements from one finite batch; heap values include Java objects only. */
public record BenchmarkResult(
        String method,
        int warmupRequests,
        int measuredRequests,
        int poolSize,
        int completed,
        int failed,
        double totalSeconds,
        double throughputOpsPerSecond,
        double p50Ms,
        double p95Ms,
        double p99Ms,
        int platformThreadsBefore,
        int peakPlatformThreads,
        long newPlatformThreads,
        double heapBeforeMiB,
        double heapAfterMiB,
        double heapPeakMiB,
        long checksum) {

    public static String csvHeader() {
        return "method,warmup_requests,measured_requests,pool_size,completed,failed,"
                + "total_seconds,throughput_ops_per_sec,p50_ms,p95_ms,p99_ms,"
                + "platform_threads_before,peak_platform_threads,new_platform_threads,"
                + "heap_before_mib,heap_after_mib,heap_peak_mib,checksum";
    }

    public String toCsv() {
        return String.format(Locale.ROOT,
                "%s,%d,%d,%d,%d,%d,%.6f,%.6f,%.6f,%.6f,%.6f,%d,%d,%d,%.6f,%.6f,%.6f,%s",
                method, warmupRequests, measuredRequests, poolSize, completed, failed,
                totalSeconds, throughputOpsPerSecond, p50Ms, p95Ms, p99Ms,
                platformThreadsBefore, peakPlatformThreads, newPlatformThreads,
                heapBeforeMiB, heapAfterMiB, heapPeakMiB, Long.toUnsignedString(checksum));
    }

    /** Nearest-rank percentile of an unordered latency sample, in milliseconds. */
    public static double percentileMillis(long[] latenciesNanos, double percentile) {
        if (latenciesNanos == null || latenciesNanos.length == 0) {
            throw new IllegalArgumentException("A nonempty latency sample is required");
        }
        if (!Double.isFinite(percentile) || percentile <= 0 || percentile > 1) {
            throw new IllegalArgumentException("Percentile must be in (0, 1]");
        }
        long[] sorted = latenciesNanos.clone();
        for (long latency : sorted) {
            if (latency < 0) {
                throw new IllegalArgumentException("Latency cannot be negative");
            }
        }
        Arrays.sort(sorted);
        int index = (int) Math.ceil(percentile * sorted.length) - 1;
        return sorted[index] / 1_000_000.0;
    }
}
