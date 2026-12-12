import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.concurrent.locks.LockSupport;
import java.util.zip.CRC32;

import static java.nio.file.StandardOpenOption.*;

/** One isolated run. The caller supplies an empty directory for each JVM. */
public final class RateFileBenchmark {
    enum Method { RAF, CHANNEL, MAPPED }
    static final int RECORD = 64, BLOCK = 64 * 1024;
    static final int SEED = 42;
    static final String[] CODES = {"USD", "EUR", "CNY", "GBP", "JPY"};
    static final long[] BASE = {90_000_000, 100_000_000, 12_000_000, 115_000_000, 600_000};

    // Synthetic prices and changes in millionths. Big-endian, no variable-length strings.
    static byte[] generate(int n) {
        var data = ByteBuffer.allocate(Math.multiplyExact(n, RECORD));
        for (int i = 0; i < n; i++) {
            int day = i / 5, code = i % 5;
            long previous = price(day - 1, code), current = price(day, code);
            data.putInt(day);
            for (int j = 0; j < 3; j++) data.put((byte) CODES[code].charAt(j));
            data.put((byte) 0).putInt(day).putInt(day - 1);
            data.putLong(current).putLong(previous).putLong(current - previous);
            data.putLong(Math.round((current - previous) * 100_000_000.0 / previous));
            data.putLong(day * 86_400_000L).putLong(i);
        }
        return data.array();
    }

    static long price(int day, int code) {
        return BASE[code] + Math.floorMod(7919L * day + code * 13, 100_003);
    }

    static int[] permutation(int n) {
        var random = new Random(SEED);
        var order = new int[n];
        for (int i = 0; i < n; i++) {
            int j = random.nextInt(i + 1);
            order[i] = order[j];
            order[j] = i;
        }
        return order;
    }

    // Same 64 KiB blocks on all paths. The write includes opening and flushing the file.
    static final class RateFile implements AutoCloseable {
        private final Method method;
        private final RandomAccessFile raf;
        private final FileChannel channel;
        private MappedByteBuffer mapped;

        RateFile(Method method, Path path) throws IOException {
            this.method = method;
            raf = method == Method.RAF ? new RandomAccessFile(path.toFile(), "rw") : null;
            channel = raf == null ? FileChannel.open(path, CREATE_NEW, READ, WRITE) : raf.getChannel();
        }

        void write(ByteBuffer data) throws IOException {
            int size = data.capacity();
            if (method == Method.MAPPED) mapped = channel.map(FileChannel.MapMode.READ_WRITE, 0, size);
            for (int pos = 0; pos < size; pos += BLOCK) {
                int len = Math.min(BLOCK, size - pos);
                switch (method) {
                    case RAF -> raf.write(data.array(), pos, len);
                    case CHANNEL -> {
                        data.limit(pos + len).position(pos);
                        while (data.hasRemaining()) channel.write(data);
                    }
                    case MAPPED -> mapped.put(data.array(), pos, len);
                }
            }
        }

        void flush() throws IOException {
            // force() on the channel alone does not guarantee flushing mapped writes.
            if (mapped != null) mapped.force();
            channel.force(true);
        }

        void rewind() throws IOException {
            switch (method) {
                case RAF -> raf.seek(0);
                case CHANNEL -> channel.position(0);
                case MAPPED -> mapped.position(0);
            }
        }

        // offset = -1 continues a sequential scan. Otherwise use a positional read.
        void read(ByteBuffer buffer, int len, int offset) throws IOException {
            switch (method) {
                case RAF -> {
                    if (offset >= 0) raf.seek(offset);
                    raf.readFully(buffer.array(), 0, len);
                }
                case CHANNEL -> {
                    buffer.clear().limit(len);
                    while (buffer.hasRemaining()) {
                        int n = offset < 0 ? channel.read(buffer) : channel.read(buffer, offset + buffer.position());
                        if (n < 0) throw new EOFException();
                    }
                }
                case MAPPED -> {
                    if (offset < 0) mapped.get(buffer.array(), 0, len);
                    else mapped.get(offset, buffer.array(), 0, len);
                }
            }
        }

        // Outside the benchmark, replace the middle record, verify and restore it.
        void patch(byte[] data, int index) throws IOException {
            int offset = Math.multiplyExact(index, RECORD);
            if (index < 0 || offset > data.length - RECORD) throw new IndexOutOfBoundsException(index);
            var expected = java.util.Arrays.copyOfRange(data, offset, offset + RECORD);
            var changed = expected.clone();
            changed[55] ^= 1; // change the timestamp by one millisecond
            raf.seek(offset);
            raf.write(changed);
            var actual = new byte[RECORD];
            raf.seek(offset);
            raf.readFully(actual);
            if (!java.util.Arrays.equals(actual, changed)) throw new IOException("Patch failed");
            raf.seek(offset);
            raf.write(expected);
            raf.getFD().sync();
        }

        @Override public void close() throws IOException {
            if (raf == null) channel.close();
            else raf.close();
        }
    }

    record Times(long write, long flush, long sequential, long random, long sequentialCrc, long randomCrc) {}

    static Times run(Method method, Path path, int count) throws IOException {
        var data = ByteBuffer.wrap(generate(count));
        int[] order = permutation(count);
        var buffer = ByteBuffer.allocate(BLOCK);
        var seq = new CRC32();
        var random = new CRC32();
        long start = System.nanoTime();
        try (var file = new RateFile(method, path)) {
            file.write(data);
            long copied = System.nanoTime();
            file.flush();
            long written = System.nanoTime();
            file.rewind();
            for (int pos = 0; pos < data.capacity(); pos += BLOCK) {
                int len = Math.min(BLOCK, data.capacity() - pos);
                file.read(buffer, len, -1);
                seq.update(buffer.array(), 0, len);
            }
            long scanned = System.nanoTime();
            for (int i : order) {
                file.read(buffer, RECORD, i * RECORD);
                random.update(buffer.array(), 0, RECORD);
            }
            long end = System.nanoTime();
            if (method == Method.RAF) file.patch(data.array(), count / 2);
            if (Files.size(path) != data.capacity()) throw new IOException("Invalid file length");
            var check = new CRC32();
            check.update(data.array());
            if (check.getValue() != seq.getValue()) throw new IOException("Sequential CRC mismatch");
            check.reset();
            for (int i : order) check.update(data.array(), i * RECORD, RECORD);
            if (check.getValue() != random.getValue()) throw new IOException("Random CRC mismatch");
            return new Times(written - start, written - copied, scanned - written, end - scanned,
                    seq.getValue(), random.getValue());
        }
    }

    static long usedHeap() {
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }

    public static void main(String[] args) throws Exception {
        Method method = Method.valueOf(args[0]);
        int count = Integer.parseInt(args[1]);
        if (count != 10_000 && count != 50_000 && count != 100_000) throw new IllegalArgumentException();
        Path dir = Files.createDirectory(Path.of(args[2]));
        for (int i = 0; i < 2; i++) run(method, dir.resolve("warm" + i), 4096);

        long[] peak = {usedHeap()};
        var sampler = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                peak[0] = Math.max(peak[0], usedHeap());
                LockSupport.parkNanos(1_000_000);
            }
        }, "heap-sampler");
        sampler.setDaemon(true);
        sampler.start();
        Times t;
        try {
            t = run(method, dir.resolve("rates.bin"), count);
        } finally {
            sampler.interrupt();
            sampler.join();
        }
        System.out.printf(java.util.Locale.ROOT,
                "%d %d %d %d %d %d %d%n", t.write(), t.flush(), t.sequential(), t.random(),
                Math.max(peak[0], usedHeap()), t.sequentialCrc(), t.randomCrc());
    }
}
