package ru.study.dblab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.BiFunction;
import java.util.stream.IntStream;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import ru.study.rates.model.Currency;
import ru.study.rates.model.CurrencyRate;

@SpringBootTest(classes = DatabaseComparisonIT.Lab.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "spring.config.name=rates-lab",
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${LAB_PG_PORT}/rates_lab?reWriteBatchedInserts=true",
            "spring.datasource.username=rates", "spring.datasource.password=${LAB_PASSWORD}",
            "spring.sql.init.mode=always", "spring.sql.init.schema-locations=file:db-lab/schema.sql",
            "spring.jpa.hibernate.ddl-auto=validate",
            "spring.jpa.properties.hibernate.jdbc.batch_size=100",
            "spring.data.mongodb.uri=mongodb://rates:${LAB_PASSWORD}@127.0.0.1:${LAB_MONGO_PORT}/rates_lab?authSource=admin&w=1&journal=true",
            "spring.data.redis.repositories.enabled=false", "spring.data.mongodb.repositories.enabled=false",
            "logging.level.root=WARN"
        })
class DatabaseComparisonIT {
    @Configuration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = RateRow.class)
    @EnableJpaRepositories(basePackageClasses = RateRows.class)
    static class Lab {}

    @Autowired RateRows rows;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired MongoTemplate mongo;

    private static final int SEED = 5000, BATCH = 100, WRITES = 50, WARM_WRITES = 10;
    private static final int TOTAL = SEED + (WARM_WRITES + WRITES) * (1 + BATCH);
    private final Map<String, Object> timings = new LinkedHashMap<>();
    private final List<CurrencyRate> data = IntStream.range(0, TOTAL).mapToObj(this::sample).toList();
    private List<RateStore> stores;

    @Test
    void compare() throws Exception {
        var documents = new MongoRates(mongo);
        documents.createIndex();
        stores = List.of(new PostgresRates(rows, em, tx), documents);
        var info = new LinkedHashMap<String, Object>();
        info.put("java", System.getProperty("java.version"));
        info.put("postgres", jdbc.queryForObject("show server_version", String.class));
        info.put("mongo", mongo.executeCommand(new Document("buildInfo", 1)).getString("version"));
        info.put("synchronousCommit", jdbc.queryForObject("show synchronous_commit", String.class));
        info.put("fsync", jdbc.queryForObject("show fsync", String.class));
        info.put("writeConcern", mongo.getDb().getWriteConcern().toString());
        assertEquals("on", info.get("synchronousCommit"));
        assertEquals("on", info.get("fsync"));
        assertEquals(Boolean.TRUE, mongo.getDb().getWriteConcern().getJournal());
        for (var store : stores) {
            assertEquals(0, store.count());
            for (int i = 0; i < SEED; i += BATCH) store.insert(data.subList(i, i + BATCH));
        }

        measure("insertOne", WARM_WRITES, WRITES, 1, (store, i) -> {
            store.insert(data.subList(SEED + i, SEED + i + 1));
            return List.of();
        }, i -> List.of());
        measure("insertBatch", WARM_WRITES, WRITES, BATCH, (store, i) -> {
            int from = SEED + WARM_WRITES + WRITES + i * BATCH;
            store.insert(data.subList(from, from + BATCH));
            return List.of();
        }, i -> List.of());

        for (var store : stores) {
            assertEquals(TOTAL, store.count());
            for (int i : new int[]{SEED, SEED + WRITES + WARM_WRITES - 1, TOTAL - 1}) {
                var r = data.get(i);
                assertEquals(r, store.find(r.date(), r.currency()));
            }
        }
        var random = new Random(42);
        int[] keys = random.ints(400, 0, TOTAL).toArray();
        measure("findOne", 100, 300, 1, (store, i) -> {
            var key = data.get(keys[i]);
            return List.of(store.find(key.date(), key.currency()));
        }, i -> List.of(data.get(keys[i])));
        int[] days = random.ints(400, 0, TOTAL / 5).map(i -> i * 5).toArray();
        measure("filterDay", 100, 300, 5, (store, i) -> store.day(data.get(days[i]).date()),
                i -> data.subList(days[i], days[i] + 5));

        info.put("rowsPerDatabase", TOTAL);
        info.put("postgresIndex", jdbc.queryForObject(
                "select indexdef from pg_indexes where tablename='lab_rate'", String.class));
        info.put("mongoIndexes", mongo.getCollection("lab_rate").listIndexes()
                .map(Document::toJson).into(new ArrayList<>()));
        assertTrue(info.get("postgresIndex").toString().contains("(requested_date, currency)"),
                info.get("postgresIndex").toString());
        info.put("postgresDayPlan", jdbc.queryForList(
                "EXPLAIN SELECT * FROM lab_rate WHERE requested_date = DATE '2020-03-05'", String.class));
        var explain = mongo.executeCommand(new Document("explain", new Document("find", "lab_rate")
                .append("filter", new Document("date", "2020-03-05"))).append("verbosity", "executionStats"));
        var stats = explain.get("executionStats", Document.class);
        info.put("mongoDayPlan", Map.of("keysExamined", stats.get("totalKeysExamined"),
                "documentsExamined", stats.get("totalDocsExamined"), "returned", stats.get("nReturned")));
        info.put("operations", timings);
        Path output = Path.of("results/databases");
        Files.createDirectories(output);
        new ObjectMapper().writerWithDefaultPrettyPrinter()
                .writeValue(output.resolve("measurements.json").toFile(), info);
    }

    private void measure(String name, int warmup, int count, int items,
                         BiFunction<RateStore, Integer, List<CurrencyRate>> operation,
                         java.util.function.IntFunction<List<CurrencyRate>> expected) {
        long[][] nanos = new long[2][count];
        for (int i = 0; i < warmup + count; i++) {
            for (int j = 0; j < 2; j++) {
                int index = (i + j) % 2;
                RateStore store = stores.get(index);
                long start = System.nanoTime();
                var result = operation.apply(store, i);
                long elapsed = System.nanoTime() - start;
                if (i >= warmup) nanos[index][i - warmup] = elapsed;
                assertEquals(expected.apply(i),
                        result.stream().sorted(Comparator.comparing(CurrencyRate::currency)).toList());
            }
        }
        timings.put(name, Map.of("warmup", warmup, "itemsPerCall", items,
                "postgres", new Stats(nanos[0]), "mongo", new Stats(nanos[1])));
    }

    record Stats(double meanMs, double medianMs, double p95Ms, double callsPerSecond, long[] samplesNs) {
        Stats(long[] samples) {
            this(java.util.Arrays.stream(samples).average().orElseThrow() / 1e6,
                    percentile(samples, .50), percentile(samples, .95),
                    1e9 * samples.length / java.util.Arrays.stream(samples).sum(), samples);
        }
        private static double percentile(long[] samples, double quantile) {
            return java.util.Arrays.stream(samples).sorted().toArray()[(int) Math.ceil(samples.length * quantile) - 1] / 1e6;
        }
    }

    private CurrencyRate sample(int index) {
        int position = index % 5;
        LocalDate date = LocalDate.of(2018, 1, 1).plusDays(index / 5);
        var names = List.of("Доллар США", "Евро", "Юань", "Фунт стерлингов", "Иена");
        var base = List.of(900000, 1000000, 120000, 1150000, 6000).get(position);
        var previous = BigDecimal.valueOf(base + index / 5, 4).setScale(10);
        var change = BigDecimal.valueOf(index % 17 - 8, 4).setScale(10);
        var percent = change.multiply(BigDecimal.valueOf(100)).divide(previous, 6, RoundingMode.HALF_UP);
        return new CurrencyRate(date, Currency.values()[position], names.get(position), date, date.minusDays(1),
                previous.add(change), previous, change, percent, date.atStartOfDay().toInstant(ZoneOffset.UTC));
    }
}
