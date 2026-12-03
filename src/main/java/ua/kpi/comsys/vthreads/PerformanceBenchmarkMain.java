package ua.kpi.comsys.vthreads;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * A finite I/O load test, not a CPU microbenchmark. Every approach uses the same
 * virtual-thread load driver to call the required synchronous service API.
 * Driver threads only wait for service results; agency I/O runs on each engine's
 * own executor. Thus the driver does not create 10,000 platform caller threads.
 * ThreadMXBean counts Java platform threads, including JVM infrastructure and
 * virtual-thread carriers, but excludes the virtual threads themselves.
 */
public final class PerformanceBenchmarkMain {
    private static final double BYTES_PER_MIB = 1024.0 * 1024.0;

    private PerformanceBenchmarkMain() {
    }

    public static void main(String[] args) throws IOException {
        Config config = Config.parse(args);
        if (config.help()) {
            printHelp();
            return;
        }
        System.out.printf(Locale.ROOT,
                "Java %s | %s %s | processors=%d | maxHeapMiB=%.1f%n",
                System.getProperty("java.version"), System.getProperty("os.name"),
                System.getProperty("os.arch"), Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory() / BYTES_PER_MIB);
        System.out.printf(Locale.ROOT,
                "Each approach: warmup=%d, measured=%d, platform pool=%d, agency delay=300..700 ms%n",
                config.warmup(), config.requests(), config.poolSize());
        System.out.println("Latency includes queue wait from driver submission to verdict.");
        System.out.println("Peak threads: Java platform threads including infrastructure/carriers; virtual threads excluded.");
        System.out.println("Heap: Java heap only, sampled every 10 ms; no forced GC between approaches.");

        List<Approach> approaches = List.of(
                new Approach("ThreadPool", () -> new ThreadPoolFinancialScoringEngine(config.poolSize())),
                new Approach("CompletableFuture", () -> new CompletableFutureFinancialScoringEngine(config.poolSize())),
                new Approach("VirtualThreads", VirtualThreadFinancialScoringEngine::new));
        List<BenchmarkResult> results = new ArrayList<>();
        int[] expectedDecisions = null;
        for (Approach approach : approaches) {
            try (FinancialScoringEngine engine = approach.factory().get()) {
                System.out.printf("%n%s: warming up...%n", approach.name());
                Batch warmup = executeBatch(engine, config.warmup());
                requireSuccessful(warmup, approach.name() + " warmup");
                System.out.printf("%s: measuring...%n", approach.name());
                Measurement measurement = measure(approach.name(), engine, config);
                BenchmarkResult result = measurement.result();
                results.add(result);
                writeCsv(config.output(), results);
                printResult(result);
                requireSuccessful(measurement.batch(), approach.name() + " measurement");
                if (expectedDecisions == null) {
                    expectedDecisions = measurement.batch().decisions();
                } else if (!Arrays.equals(expectedDecisions, measurement.batch().decisions())) {
                    throw new IllegalStateException("Scoring decisions differ between approaches");
                }
            }
        }
        System.out.printf("%nAll approaches produced identical decisions for all %d measured requests.%n",
                config.requests());
        System.out.println("CSV: " + config.output().toAbsolutePath().normalize());
    }

    private static Measurement measure(String method, FinancialScoringEngine engine, Config config) {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        AtomicLong peakHeapBytes = new AtomicLong(usedHeapBytes());
        ScheduledExecutorService sampler = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon(true).name("benchmark-heap-sampler").factory());
        try {
            sampler.scheduleAtFixedRate(() -> peakHeapBytes.accumulateAndGet(usedHeapBytes(), Math::max),
                    0, 10, TimeUnit.MILLISECONDS);
            // Start the sampler before the baseline so its thread is infrastructure.
            sampler.submit(() -> { }).get();
            long heapBefore = usedHeapBytes();
            peakHeapBytes.accumulateAndGet(heapBefore, Math::max);
            threads.resetPeakThreadCount();
            int platformBefore = threads.getThreadCount();
            long startedBefore = threads.getTotalStartedThreadCount();
            Batch batch = executeBatch(engine, config.requests());
            int peakThreads = threads.getPeakThreadCount();
            long newThreads = threads.getTotalStartedThreadCount() - startedBefore;
            long heapAfter = usedHeapBytes();
            peakHeapBytes.accumulateAndGet(heapAfter, Math::max);
            double seconds = batch.elapsedNanos() / 1_000_000_000.0;
            BenchmarkResult result = new BenchmarkResult(method, config.warmup(), config.requests(),
                    method.equals("VirtualThreads") ? 0 : config.poolSize(),
                    batch.completed(), batch.failed(), seconds, batch.completed() / seconds,
                    BenchmarkResult.percentileMillis(batch.latenciesNanos(), 0.50),
                    BenchmarkResult.percentileMillis(batch.latenciesNanos(), 0.95),
                    BenchmarkResult.percentileMillis(batch.latenciesNanos(), 0.99),
                    platformBefore, peakThreads, newThreads, heapBefore / BYTES_PER_MIB,
                    heapAfter / BYTES_PER_MIB, peakHeapBytes.get() / BYTES_PER_MIB,
                    checksum(batch.decisions()));
            return new Measurement(result, batch);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Benchmark interrupted", exception);
        } catch (ExecutionException exception) {
            throw new IllegalStateException("Heap sampler failed to start", exception.getCause());
        } finally {
            sampler.shutdownNow();
        }
    }

    private static Batch executeBatch(FinancialScoringEngine engine, int count) {
        List<CreditRequest> requests = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            requests.add(new CreditRequest(Long.toString(1_000_000_000L + i),
                    new BigDecimal("50000.00"), 24));
        }
        long[] latencies = new long[count];
        int[] decisions = new int[count];
        int completed = 0;
        int failed = 0;
        Throwable firstFailure = null;
        List<Future<Observation>> pending = new ArrayList<>(count);
        long started = System.nanoTime();
        try (var driver = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                for (CreditRequest request : requests) {
                    long submittedAt = System.nanoTime();
                    pending.add(driver.submit(() -> {
                        try {
                            ScoringVerdict verdict = engine.evaluateRequest(request);
                            return new Observation(System.nanoTime() - submittedAt,
                                    verdict.finalScore() * 2 + (verdict.approved() ? 1 : 0), null);
                        } catch (RuntimeException exception) {
                            return new Observation(System.nanoTime() - submittedAt, -1, exception);
                        }
                    }));
                }
                for (int i = 0; i < pending.size(); i++) {
                    try {
                        Observation observation = pending.get(i).get();
                        latencies[i] = observation.latencyNanos();
                        decisions[i] = observation.decision();
                        if (observation.failure() == null) {
                            completed++;
                        } else {
                            failed++;
                            if (firstFailure == null) {
                                firstFailure = observation.failure();
                            }
                        }
                    } catch (ExecutionException exception) {
                        failed++;
                        decisions[i] = -1;
                        latencies[i] = System.nanoTime() - started;
                        if (firstFailure == null) {
                            firstFailure = exception.getCause();
                        }
                    }
                }
            } catch (InterruptedException exception) {
                // Cancel before close(), which otherwise waits for outstanding calls.
                pending.forEach(future -> future.cancel(true));
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Benchmark interrupted while waiting for requests", exception);
            } catch (RuntimeException exception) {
                pending.forEach(future -> future.cancel(true));
                throw exception;
            }
        }
        return new Batch(System.nanoTime() - started, latencies, decisions,
                completed, failed, firstFailure);
    }

    private static void requireSuccessful(Batch batch, String phase) {
        if (batch.failed() != 0) {
            throw new IllegalStateException(phase + " failed for " + batch.failed() + " requests",
                    batch.firstFailure());
        }
    }

    private static long checksum(int[] decisions) {
        long hash = 0xcbf29ce484222325L;
        for (int decision : decisions) {
            hash = (hash ^ decision) * 0x100000001b3L;
        }
        return hash;
    }

    private static long usedHeapBytes() {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    private static void writeCsv(Path output, List<BenchmarkResult> results) throws IOException {
        Path absolute = output.toAbsolutePath().normalize();
        Files.createDirectories(absolute.getParent());
        List<String> lines = new ArrayList<>();
        lines.add(BenchmarkResult.csvHeader());
        results.stream().map(BenchmarkResult::toCsv).forEach(lines::add);
        Files.write(absolute, lines, StandardCharsets.UTF_8);
    }

    private static void printResult(BenchmarkResult result) {
        System.out.printf(Locale.ROOT,
                "%s: completed=%d failed=%d total=%.3f s throughput=%.2f ops/s%n"
                        + "  latency p50=%.3f p95=%.3f p99=%.3f ms%n"
                        + "  platform threads before=%d peak=%d newly started=%d%n"
                        + "  heap before=%.2f after=%.2f sampled peak=%.2f MiB; checksum=%s%n",
                result.method(), result.completed(), result.failed(), result.totalSeconds(),
                result.throughputOpsPerSecond(), result.p50Ms(), result.p95Ms(), result.p99Ms(),
                result.platformThreadsBefore(), result.peakPlatformThreads(), result.newPlatformThreads(),
                result.heapBeforeMiB(), result.heapAfterMiB(), result.heapPeakMiB(),
                Long.toUnsignedString(result.checksum()));
    }

    private static void printHelp() {
        System.out.println("Usage: PerformanceBenchmarkMain [options]");
        System.out.println("  --warmup N     Warmup requests per approach (default 1000, minimum 0)");
        System.out.println("  --requests N   Measured requests per approach (default 10000, minimum 1)");
        System.out.println("  --pool-size N  Workers in each platform executor (default 128, minimum 1)");
        System.out.println("  --output PATH  CSV output (default results/benchmark.csv)");
        System.out.println("  --help         Print this help");
    }

    private record Approach(String name, Supplier<FinancialScoringEngine> factory) { }

    private record Observation(long latencyNanos, int decision, Throwable failure) { }

    private record Batch(long elapsedNanos, long[] latenciesNanos, int[] decisions,
                         int completed, int failed, Throwable firstFailure) { }

    private record Measurement(BenchmarkResult result, Batch batch) { }

    private record Config(int warmup, int requests, int poolSize, Path output, boolean help) {
        private static Config parse(String[] args) {
            int warmup = 1000;
            int requests = 10000;
            int poolSize = 128;
            Path output = Path.of("results", "benchmark.csv");
            boolean help = false;
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < args.length; i++) {
                String option = args[i];
                if (!seen.add(option)) {
                    throw new IllegalArgumentException("Duplicate option: " + option);
                }
                if (option.equals("--help")) {
                    help = true;
                    continue;
                }
                if (!Set.of("--warmup", "--requests", "--pool-size", "--output").contains(option)) {
                    throw new IllegalArgumentException("Unknown option: " + option + "; use --help");
                }
                if (++i >= args.length) {
                    throw new IllegalArgumentException("Missing value for " + option);
                }
                String value = args[i];
                switch (option) {
                    case "--warmup" -> warmup = parseCount(option, value, 0);
                    case "--requests" -> requests = parseCount(option, value, 1);
                    case "--pool-size" -> poolSize = parseCount(option, value, 1);
                    case "--output" -> {
                        if (value.isBlank()) {
                            throw new IllegalArgumentException("Output path cannot be blank");
                        }
                        output = Path.of(value);
                    }
                    default -> throw new IllegalArgumentException("Unknown option: " + option);
                }
            }
            return new Config(warmup, requests, poolSize, output, help);
        }

        private static int parseCount(String option, String value, int minimum) {
            try {
                int number = Integer.parseInt(value);
                if (number < minimum) {
                    throw new IllegalArgumentException(option + " must be >= " + minimum);
                }
                return number;
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException(option + " requires an integer", exception);
            }
        }
    }
}
