package ru.study.rates.adapter;

import java.util.List;
import org.springframework.transaction.annotation.Transactional;
import ru.study.rates.domain.port.RateResultPublisher;
import ru.study.rates.model.CurrencyRate;
import ru.study.rates.repository.RateRepository;

public class JdbcRatePublisher implements RateResultPublisher {
    private final RateRepository repository;
    public JdbcRatePublisher(RateRepository repository) {
        this.repository = repository;
    }
    @Override
    @Transactional
    public void publish(List<CurrencyRate> rates) {
        repository.saveAll(rates);
    }
}
