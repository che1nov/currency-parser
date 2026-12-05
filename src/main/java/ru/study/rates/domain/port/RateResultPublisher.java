package ru.study.rates.domain.port;

import java.util.List;
import ru.study.rates.model.CurrencyRate;

public interface RateResultPublisher {
    /** Сохраняет весь набор или сообщает об ошибке; частичная публикация не допускается. */
    void publish(List<CurrencyRate> rates);
}
