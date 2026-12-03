package ua.kpi.comsys.vthreads;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BenchmarkResultTest {
    @Test
    void usesNearestRankPercentilesWithoutMutatingTheSample() {
        long[] sample = {100_000_000, 1_000_000, 10_000_000, 20_000_000};
        long[] original = sample.clone();

        assertEquals(10.0, BenchmarkResult.percentileMillis(sample, 0.50));
        assertEquals(100.0, BenchmarkResult.percentileMillis(sample, 0.95));
        assertEquals(100.0, BenchmarkResult.percentileMillis(sample, 0.99));
        assertArrayEquals(original, sample);
    }

    @Test
    void supportsOneSubMillisecondObservation() {
        assertEquals(0.123456,
                BenchmarkResult.percentileMillis(new long[]{123456}, 0.99));
    }

    @Test
    void rejectsInvalidPercentilesAndSamples() {
        assertThrows(IllegalArgumentException.class,
                () -> BenchmarkResult.percentileMillis(null, 0.5));
        assertThrows(IllegalArgumentException.class,
                () -> BenchmarkResult.percentileMillis(new long[0], 0.5));
        assertThrows(IllegalArgumentException.class,
                () -> BenchmarkResult.percentileMillis(new long[]{-1}, 0.5));
        for (double percentile : new double[]{0, -0.1, 1.1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class,
                    () -> BenchmarkResult.percentileMillis(new long[]{1}, percentile));
        }
    }

    @Test
    void rejectsInvalidCommandLineBeforeStartingAnyIo() {
        for (String[] args : new String[][]{
                {"--requests", "0"}, {"--warmup", "-1"}, {"--pool-size", "0"},
                {"--requests", "many"}, {"--unknown"}, {"--output"},
                {"--requests", "1", "--requests", "2"}}) {
            assertThrows(IllegalArgumentException.class, () -> PerformanceBenchmarkMain.main(args));
        }
    }
}
