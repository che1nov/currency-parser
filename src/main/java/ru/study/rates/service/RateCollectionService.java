package ru.study.rates.service;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import ru.study.rates.domain.CollectRates;
import org.springframework.cache.annotation.CacheEvict;
import ru.study.rates.adapter.CbrClient;
import ru.study.rates.adapter.CollectionJournal;
import ru.study.rates.adapter.FileRateStore;
import ru.study.rates.domain.SourceException;
import ru.study.rates.model.CurrencyRate;

@Service
public class RateCollectionService {
    private static final Logger log = LoggerFactory.getLogger(RateCollectionService.class);
    private final MeterRegistry meters;
    private final CbrClient client;
    private final CollectRates useCase;
    private final String sourceMode;
    private final Clock clock;
    private final FileRateStore fileStore;
    private final CollectionJournal journal;
    // Two dates occupy the four HTTP workers. No lock is held during I/O.
    private final Map<LocalDate, Instant> active = new LinkedHashMap<>();
    private CollectionStatus last = new CollectionStatus("IDLE", null, null, null, null, 0, null, null);

    public RateCollectionService(MeterRegistry meters, CbrClient client, CollectRates useCase, Clock clock,
                                 FileRateStore fileStore, CollectionJournal journal,
                                 @Value("${collector.source:cbr}") String sourceMode) {
        this.meters = meters;
        this.client = client;
        for (String outcome : List.of("success", "error")) {
            meters.counter("rates.collections", "outcome", outcome);
        }
        meters.counter("rates.rows.committed");
        meters.counter("rates.collections.rejected");
        Timer.builder("rates.parse").publishPercentileHistogram().register(meters);
        this.useCase = useCase;
        this.clock = clock;
        this.fileStore = fileStore;
        this.journal = journal;
        this.sourceMode = sourceMode;
    }

    // Метод возвращается после commit H2. Очищаются все варианты фильтрации и сортировки.
    @CacheEvict(cacheNames = "rates", allEntries = true)
    public List<CurrencyRate> collect(LocalDate date, String sourceUrl) {
        validateDate(date);
        if ("file".equals(sourceMode) && sourceUrl != null) {
            throw new IllegalArgumentException("В файловом режиме не передавайте sourceUrl");
        }
        if ("cbr".equals(sourceMode)) client.validateSource(sourceUrl);
        var startedAt = clock.instant();
        if (!reserve(date, startedAt)) {
            meters.counter("rates.collections.rejected").increment();
            throw new CollectionBusyException();
        }
        var sample = Timer.start(meters);
        try (var stage = new Stage("rates.collect")) {
            log.info("Collecting rates date={}", date);
            journal.record(startedAt, "STARTED", date, 0);
            var rates = useCase.collect(date);
            meters.counter("rates.rows.committed").increment(rates.size());
            String snapshotError;
            try (var snapshot = new Stage("rates.snapshot")) {
                snapshotError = saveSnapshot(date, rates);
            }
            meters.counter("rates.collections", "outcome", "success").increment();
            var completedAt = clock.instant();
            finish(date, startedAt, completedAt, rates.size(), null, snapshotError);
            journal.record(completedAt, "SUCCEEDED", date, rates.size());
            log.info("Rates saved date={} count={}", date, rates.size());
            return rates;
        } catch (RuntimeException ex) {
            meters.counter("rates.collections", "outcome", "error").increment();
            String message = ex instanceof SourceException ? ex.getMessage() : "Не удалось сохранить курсы";
            finish(date, startedAt, clock.instant(), 0, message, null);
            journal.record(clock.instant(), "FAILED", date, 0);
            log.error("Collection failed date={}", date, ex);
            throw ex;
        } finally {
            release(date);
            sample.stop(meters.timer("rates.parse"));
        }
    }

    private String saveSnapshot(LocalDate date, List<CurrencyRate> rates) {
        try {
            fileStore.save(date, rates);
            return null;
        } catch (IOException ex) {
            // Файловая система и H2 не входят в общую транзакцию. H2 уже зафиксирована.
            log.error("Snapshot write failed date={}", date, ex);
            journal.record(clock.instant(), "SNAPSHOT_FAILED", date, rates.size());
            return "Курсы сохранены в H2, но JSON-снимок не обновлён; повторите сбор";
        }
    }

    private synchronized boolean reserve(LocalDate date, Instant start) {
        return active.size() < 2 && active.putIfAbsent(date, start) == null;
    }

    private synchronized void release(LocalDate date) {
        active.remove(date);
    }

    private synchronized void finish(LocalDate date, Instant start, Instant end, int count,
                                     String error, String snapshotError) {
        last = new CollectionStatus(error == null ? "SUCCEEDED" : "FAILED", date, start, end,
                error == null ? end : last.lastSuccessAt(), count, error, snapshotError);
    }

    public synchronized CollectionStatus status() {
        if (active.isEmpty()) return last;
        var running = active.entrySet().iterator().next();
        return new CollectionStatus("RUNNING", running.getKey(), running.getValue(), null,
                last.lastSuccessAt(), 0, null, null);
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    public void validateDate(LocalDate date) { useCase.validateDate(date); }

    public String sourceDescription() {
        return "file".equals(sourceMode) ? "file:configured-directory (учебные данные в file-demo)" : client.sourceDescription();
    }

    public record CollectionStatus(String state, LocalDate date, Instant startedAt, Instant completedAt,
                                   Instant lastSuccessAt, int savedCount, String error, String snapshotError) { }
}
