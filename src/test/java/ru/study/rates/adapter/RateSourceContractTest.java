package ru.study.rates.adapter;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import ru.study.rates.domain.CollectRates;
import ru.study.rates.domain.SourceException;
import ru.study.rates.domain.port.RateResultPublisher;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class RateSourceContractTest {
    private final FileRateSource file = new FileRateSource(new DefaultResourceLoader(),
            JsonMapper.builder().addModule(new JavaTimeModule()).build(),"classpath:/demo-rates/");

    @Test void swapsRestForFileWithoutChangingUseCase() throws Exception {
        var date = LocalDate.of(2024,3,5);
        var expected = file.load(date);
        var http = new RestTemplate();
        var mockServer = MockRestServiceServer.bindTo(http).ignoreExpectOrder(true).build();
        for (var day : new LocalDate[]{date,date.minusDays(1)}) {
            var snapshot = day.equals(date) ? expected.current() : expected.previous();
            var xml = new StringBuilder("<ValCurs Date=\"" + (day.equals(date) ? "05.03.2024" : "04.03.2024") + "\">");
            snapshot.quotes().forEach((currency,quote) -> xml.append("<Valute><CharCode>").append(currency.name())
                    .append("</CharCode><Name>").append(quote.name()).append("</Name><Nominal>1</Nominal><Value>")
                    .append(quote.rublesPerUnit()).append("</Value></Valute>"));
            xml.append("</ValCurs>");
            mockServer.expect(requestTo("https://www.cbr.ru/scripts/XML_daily.asp?date_req=" + (day.equals(date) ? "05/03/2024" : "04/03/2024")))
                    .andRespond(withSuccess(xml.toString().getBytes(StandardCharsets.UTF_8),MediaType.APPLICATION_XML));
        }
        var executor = Executors.newFixedThreadPool(2);
        try {
            var clock = Clock.fixed(Instant.parse("2024-03-05T12:00:00Z"),ZoneId.of("Europe/Moscow"));
            var sink = mock(RateResultPublisher.class);
            var fromFile = new CollectRates(file,sink,clock).collect(date);
            var fromRest = new CollectRates(new CbrRateSource(new CbrClient(http),executor),sink,clock).collect(date);
            assertThat(fromRest).usingRecursiveComparison().withComparatorForType(BigDecimal::compareTo,BigDecimal.class).isEqualTo(fromFile);
            verify(sink,times(2)).publish(anyList());
            mockServer.verify();
        } finally { executor.shutdownNow(); executor.awaitTermination(3,TimeUnit.SECONDS); }
    }

    @Test void missingFileHasExplicitError() {
        assertThatThrownBy(() -> file.load(LocalDate.of(2024,3,6))).isInstanceOf(SourceException.class)
                .hasMessageContaining("2024-03-06");
    }
}
