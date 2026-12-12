package ru.study.rates.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(value = 2, jvmArgsAppend = {"-Xms256m", "-Xmx256m", "-Djava.util.concurrent.ForkJoinPool.common.parallelism=3"})
public class ParseBenchmark {
    private final LocalDate day = LocalDate.of(2024, 3, 5);
    private final CbrClient client = new CbrClient(null);
    private List<byte[]> batch;

    @Setup public void setup() throws Exception {
        batch = java.util.Collections.nCopies(8, Files.readAllBytes(Path.of("performance/quotes.xml")));
        if (loop() != 40 || stream() != 40 || parallel() != 40) throw new AssertionError();
    }

    private int parse(byte[] bytes) {
        try {
            return client.parse(bytes, day).quotes().size();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Benchmark public int loop() {
        int count = 0;
        for (byte[] bytes : batch) count += parse(bytes);
        return count;
    }

    @Benchmark public int stream() {
        return batch.stream().mapToInt(this::parse).sum();
    }

    @Benchmark public int parallel() {
        return batch.parallelStream().mapToInt(this::parse).sum();
    }
}
