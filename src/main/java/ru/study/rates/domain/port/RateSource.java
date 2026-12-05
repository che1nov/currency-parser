package ru.study.rates.domain.port;

import java.time.LocalDate;
import ru.study.rates.model.RateSnapshot;

/** Два снимка, необходимые для сравнения выбранного и предыдущего календарного дня. */
public interface RateSource {
    Snapshots load(LocalDate date);
    record Snapshots(RateSnapshot current, RateSnapshot previous) { }
}
