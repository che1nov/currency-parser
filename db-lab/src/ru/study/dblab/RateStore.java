package ru.study.dblab;

import java.time.LocalDate;
import java.util.List;
import ru.study.rates.model.Currency;
import ru.study.rates.model.CurrencyRate;

/** Вставка новых ключей. Атомарность пакета зависит от хранилища. */
interface RateStore {
    void insert(List<CurrencyRate> rates);
    CurrencyRate find(LocalDate date, Currency currency);
    List<CurrencyRate> day(LocalDate date);
    long count();
}
