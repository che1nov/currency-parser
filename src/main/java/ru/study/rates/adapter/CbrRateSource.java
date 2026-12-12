package ru.study.rates.adapter;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import ru.study.rates.domain.SourceException;
import ru.study.rates.domain.port.RateSource;
import ru.study.rates.model.RateSnapshot;

/** Сетевой адаптер сохраняет параллельную загрузку и общий дедлайн прежнего сервиса. */
public final class CbrRateSource implements RateSource {
    private final CbrClient client;
    private final ExecutorService executor;
    public CbrRateSource(CbrClient client, ExecutorService executor) {
        this.client = client;
        this.executor = executor;
    }
    @Override public Snapshots load(LocalDate date) {
        var futures = new ArrayList<Future<RateSnapshot>>(2);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        try {
            futures.add(executor.submit(io.opentelemetry.context.Context.current().wrap(() -> client.fetch(date))));
            futures.add(executor.submit(io.opentelemetry.context.Context.current().wrap(() -> client.fetch(date.minusDays(1)))));
            return new Snapshots(await(futures.get(0), deadline), await(futures.get(1), deadline));
        } finally {
            futures.forEach(future -> { if (!future.isDone()) future.cancel(true); });
        }
    }
    private RateSnapshot await(Future<RateSnapshot> future, long deadline) {
        try {
            return future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new SourceException("Сбор курсов прерван", ex);
        } catch (TimeoutException ex) {
            throw new SourceException("Превышено время ожидания курсов ЦБ РФ", ex);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof SourceException sourceException) throw sourceException;
            throw new SourceException("Не удалось получить курсы ЦБ РФ", ex.getCause());
        }
    }
}
