package ru.study.rates.domain;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.study.rates.domain.port.RateResultPublisher;
import ru.study.rates.domain.port.RateSource;
import ru.study.rates.model.Currency;
import ru.study.rates.model.CurrencyRate;
import ru.study.rates.model.RateSnapshot;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CollectRatesTest {
    private static final LocalDate DATE = LocalDate.of(2024, 3, 5);
    private final RateSource source = mock(RateSource.class);
    private final RateResultPublisher publisher = mock(RateResultPublisher.class);
    private final Clock clock = Clock.fixed(Instant.parse("2024-03-05T10:00:00Z"), ZoneId.of("Europe/Moscow"));
    private final CollectRates useCase = new CollectRates(source, publisher, clock);

    @Test void calculatesAndPublishesOneImmutableBatch() {
        when(source.load(DATE)).thenReturn(new RateSource.Snapshots(snapshot(DATE,"102"),snapshot(DATE.minusDays(1),"100")));
        var rates = useCase.collect(DATE);
        assertThat(rates).hasSize(5).allSatisfy(rate -> {
            assertThat(rate.change()).isEqualByComparingTo("2");
            assertThat(rate.changePercent()).isEqualByComparingTo("2.000000");
            assertThat(rate.fetchedAt()).isEqualTo(clock.instant());
        });
        var ordered = inOrder(source,publisher);
        ordered.verify(source).load(DATE);
        ordered.verify(publisher).publish(rates);
        ordered.verifyNoMoreInteractions();
        assertThatThrownBy(() -> rates.clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test void calculatesNegativeChangeWithSixDigitRounding() {
        when(source.load(DATE)).thenReturn(new RateSource.Snapshots(snapshot(DATE,"2"),snapshot(DATE.minusDays(1),"3")));
        var rate = useCase.collect(DATE).get(0);
        assertThat(rate.change()).isEqualByComparingTo("-1");
        assertThat(rate.changePercent()).isEqualByComparingTo("-33.333333");
    }

    @Test void unchangedEffectiveDateProducesZeroChange() {
        var snapshot = snapshot(DATE.minusDays(3),"100");
        when(source.load(DATE)).thenReturn(new RateSource.Snapshots(snapshot,snapshot));
        assertThat(useCase.collect(DATE)).allSatisfy(rate -> assertThat(rate.change()).isEqualByComparingTo("0"));
    }

    @Test void validatesDateBeforeTouchingPorts() {
        for (var date : new LocalDate[]{null,LocalDate.of(1999,1,1),DATE.plusDays(1)}) {
            assertThatThrownBy(() -> useCase.collect(date)).isInstanceOf(IllegalArgumentException.class);
        }
        verifyNoInteractions(source,publisher);
    }

    @Test void rejectsMissingCurrencyAndNonpositiveRateWithoutPublishing() {
        var quotes = new EnumMap<Currency,RateSnapshot.Quote>(snapshot(DATE,"100").quotes());
        quotes.remove(Currency.USD);
        when(source.load(DATE)).thenReturn(new RateSource.Snapshots(new RateSnapshot(DATE,quotes),snapshot(DATE.minusDays(1),"100")));
        assertThatThrownBy(() -> useCase.collect(DATE)).isInstanceOf(SourceException.class);
        when(source.load(DATE)).thenReturn(new RateSource.Snapshots(snapshot(DATE,"100"),snapshot(DATE.minusDays(1),"0")));
        assertThatThrownBy(() -> useCase.collect(DATE)).isInstanceOf(SourceException.class);
        verifyNoInteractions(publisher);
    }

    @Test void rejectsSnapshotFromFuture() {
        when(source.load(DATE)).thenReturn(new RateSource.Snapshots(snapshot(DATE.plusDays(1),"100"),snapshot(DATE.minusDays(1),"100")));
        assertThatThrownBy(() -> useCase.collect(DATE)).isInstanceOf(SourceException.class);
        verifyNoInteractions(publisher);
    }

    @Test void sourceFailureDoesNotPublishAndPublisherFailureIsNotHidden() {
        var failure = new SourceException("No data");
        when(source.load(DATE)).thenThrow(failure);
        assertThatThrownBy(() -> useCase.collect(DATE)).isSameAs(failure);
        verifyNoInteractions(publisher);
        reset(source);
        when(source.load(DATE)).thenReturn(new RateSource.Snapshots(snapshot(DATE,"100"),snapshot(DATE.minusDays(1),"100")));
        var saveFailure = new IllegalStateException("Cannot publish");
        doThrow(saveFailure).when(publisher).publish(anyList());
        assertThatThrownBy(() -> useCase.collect(DATE)).isSameAs(saveFailure);
    }

    private RateSnapshot snapshot(LocalDate date,String value) {
        var quotes = new EnumMap<Currency,RateSnapshot.Quote>(Currency.class);
        for (var currency : Currency.values()) quotes.put(currency,new RateSnapshot.Quote(currency.name(),new BigDecimal(value)));
        return new RateSnapshot(date,quotes);
    }
}
