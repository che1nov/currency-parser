package ru.study.dblab;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import ru.study.rates.model.Currency;
import ru.study.rates.model.CurrencyRate;

@Entity
@Table(name = "lab_rate")
class RateRow {
    @Embeddable
    record Key(@Column(name = "requested_date") LocalDate date,
               @Enumerated(EnumType.STRING) @Column(length = 3) Currency currency) implements Serializable {}

    @EmbeddedId Key id;
    @Column(nullable = false) String name;
    @Column(nullable = false) LocalDate effectiveDate;
    @Column(nullable = false) LocalDate previousEffectiveDate;
    @Column(nullable = false, precision = 24, scale = 10) BigDecimal rate;
    @Column(nullable = false, precision = 24, scale = 10) BigDecimal previousRate;
    @Column(nullable = false, precision = 24, scale = 10) BigDecimal changeAmount;
    @Column(nullable = false, precision = 24, scale = 6) BigDecimal changePercent;
    @Column(nullable = false) Instant fetchedAt;

    protected RateRow() {}

    RateRow(CurrencyRate r) {
        id = new Key(r.date(), r.currency());
        name = r.name();
        effectiveDate = r.effectiveDate();
        previousEffectiveDate = r.previousEffectiveDate();
        rate = r.rate();
        previousRate = r.previousRate();
        changeAmount = r.change();
        changePercent = r.changePercent();
        fetchedAt = r.fetchedAt();
    }

    CurrencyRate toDomain() {
        return new CurrencyRate(id.date(), id.currency(), name, effectiveDate, previousEffectiveDate,
                rate, previousRate, changeAmount, changePercent, fetchedAt);
    }
}
