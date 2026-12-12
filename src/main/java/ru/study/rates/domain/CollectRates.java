package ru.study.rates.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import ru.study.rates.domain.port.RateResultPublisher;
import ru.study.rates.domain.port.RateSource;
import ru.study.rates.model.Currency;
import ru.study.rates.model.CurrencyRate;
import ru.study.rates.model.RateSnapshot;

/** Чистый сценарий: получить данные, рассчитать изменение, опубликовать результат. */
public final class CollectRates {
    private final RateSource source;
    private final RateResultPublisher publisher;
    private final Clock clock;

    public CollectRates(RateSource source, RateResultPublisher publisher, Clock clock) {
        this.source = Objects.requireNonNull(source);
        this.publisher = Objects.requireNonNull(publisher);
        this.clock = Objects.requireNonNull(clock);
    }

    public List<CurrencyRate> collect(LocalDate date) {
        validateDate(date);
        var pair = source.load(date);
        var result = calculate(date, pair);
        publisher.publish(result);
        return result;
    }

    private List<CurrencyRate> calculate(LocalDate date, RateSource.Snapshots pair) {
        if (pair == null) throw new SourceException("Источник не вернул снимки курсов");
        validateSnapshot(pair.current(), date);
        validateSnapshot(pair.previous(), date.minusDays(1));
        var rates = new ArrayList<CurrencyRate>();
        var fetchedAt = clock.instant();
        for (var currency : Currency.values()) {
            var current = pair.current().quotes().get(currency);
            var previous = pair.previous().quotes().get(currency);
            var change = current.rublesPerUnit().subtract(previous.rublesPerUnit());
            var percent = change.multiply(BigDecimal.valueOf(100))
                    .divide(previous.rublesPerUnit(), 6, RoundingMode.HALF_UP);
            rates.add(new CurrencyRate(date, currency, current.name(), pair.current().effectiveDate(),
                    pair.previous().effectiveDate(), current.rublesPerUnit(), previous.rublesPerUnit(),
                    change, percent, fetchedAt));
        }
        return List.copyOf(rates);
    }

    public void validateDate(LocalDate date) {
        if (date == null || date.isBefore(LocalDate.of(2000, 1, 2)) || date.isAfter(LocalDate.now(clock))) {
            throw new IllegalArgumentException("date должна быть между 2000-01-02 и сегодняшней датой по Москве");
        }
    }

    private void validateSnapshot(RateSnapshot snapshot, LocalDate requestedDate) {
        if (snapshot == null || snapshot.effectiveDate() == null || snapshot.effectiveDate().isAfter(requestedDate)) {
            throw new SourceException("Некорректная дата снимка курсов");
        }
        for (var currency : Currency.values()) {
            var quote = snapshot.quotes().get(currency);
            if (quote == null || quote.name() == null || quote.name().isBlank()
                    || quote.rublesPerUnit() == null || quote.rublesPerUnit().signum() <= 0) {
                throw new SourceException("Для всех пяти валют нужны название и положительный курс");
            }
        }
    }
}
