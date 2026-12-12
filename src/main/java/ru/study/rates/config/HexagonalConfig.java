package ru.study.rates.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.concurrent.ExecutorService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ResourceLoader;
import org.springframework.transaction.support.TransactionTemplate;
import ru.study.rates.adapter.CbrClient;
import ru.study.rates.adapter.CbrRateSource;
import ru.study.rates.adapter.FileRateSource;
import ru.study.rates.adapter.JdbcRatePublisher;
import ru.study.rates.domain.CollectRates;
import ru.study.rates.domain.port.RateResultPublisher;
import ru.study.rates.domain.port.RateSource;
import ru.study.rates.repository.RateRepository;

@Configuration
public class HexagonalConfig {
    @Bean
    @ConditionalOnProperty(name = "collector.source", havingValue = "cbr", matchIfMissing = true)
    RateSource cbrRateSource(CbrClient client, ExecutorService collectorExecutor) {
        return new CbrRateSource(client, collectorExecutor);
    }
    @Bean
    @ConditionalOnProperty(name = "collector.source", havingValue = "file")
    RateSource fileRateSource(ResourceLoader loader, ObjectMapper mapper,
                             @Value("${collector.file-directory:classpath:/demo-rates/}") String directory) {
        return new FileRateSource(loader, mapper, directory);
    }
    @Bean
    RateResultPublisher ratePublisher(RateRepository repository, TransactionTemplate transaction) {
        return new JdbcRatePublisher(repository, transaction);
    }
    @Bean
    CollectRates collectRates(RateSource source, RateResultPublisher publisher, Clock clock) {
        return new CollectRates(date -> {
            try (var stage = new ru.study.rates.service.Stage("rates.load")) {
                return source.load(date);
            }
        }, rates -> {
            try (var stage = new ru.study.rates.service.Stage("rates.commit")) {
                publisher.publish(rates);
            }
        }, clock);
    }
}
