package ru.study.rates.adapter;

import java.util.List;
import org.springframework.transaction.support.TransactionTemplate;
import ru.study.rates.domain.port.RateResultPublisher;
import ru.study.rates.model.CurrencyRate;
import ru.study.rates.repository.RateRepository;

public final class JdbcRatePublisher implements RateResultPublisher {
    private final RateRepository repository;
    private final TransactionTemplate transaction;
    public JdbcRatePublisher(RateRepository repository, TransactionTemplate transaction) {
        this.repository = repository;
        this.transaction = transaction;
    }
    @Override public void publish(List<CurrencyRate> rates) {
        transaction.executeWithoutResult(tx -> repository.saveAll(rates));
    }
}
