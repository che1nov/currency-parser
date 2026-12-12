package ru.study.dblab;

import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.support.TransactionTemplate;
import ru.study.rates.model.Currency;
import ru.study.rates.model.CurrencyRate;

interface RateRows extends JpaRepository<RateRow, RateRow.Key> {
    List<RateRow> findByIdDate(LocalDate date);
}

record PostgresRates(RateRows rows, EntityManager entityManager, TransactionTemplate tx) implements RateStore {
    @Override public void insert(List<CurrencyRate> rates) {
        // Ключ уже задан. persist не требует предварительного SELECT для merge.
        tx.executeWithoutResult(status -> rates.forEach(r -> entityManager.persist(new RateRow(r))));
    }

    @Override public CurrencyRate find(LocalDate date, Currency currency) {
        return rows.findById(new RateRow.Key(date, currency)).orElseThrow().toDomain();
    }

    @Override public List<CurrencyRate> day(LocalDate date) {
        return rows.findByIdDate(date).stream().map(RateRow::toDomain).toList();
    }

    @Override public long count() {
        return rows.count();
    }
}
