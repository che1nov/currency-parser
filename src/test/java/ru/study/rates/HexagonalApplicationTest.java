package ru.study.rates;

import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import ru.study.rates.adapter.CbrClient;
import ru.study.rates.grpc.GrpcServer;
import ru.study.rates.grpc.generated.CollectRequest;
import ru.study.rates.grpc.generated.RateCollectionGrpc;
import com.fasterxml.jackson.databind.JsonNode;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"grpc.port=0",
        "spring.datasource.url=jdbc:h2:mem:hex-test;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("file-demo")
@DirtiesContext
class HexagonalApplicationTest {
    @TempDir static Path files;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("collector.files-directory",() -> files.toString());
    }
    @Autowired TestRestTemplate rest;
    @Autowired GrpcServer grpc;
    @MockitoSpyBean CbrClient client;

    @Test void restAndGrpcShareFileUseCaseAndPersistInH2() throws Exception {
        var response = rest.postForEntity("/api/collect",java.util.Map.of("date","2024-03-05"),JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        var json = response.getBody();
        assertThat(json.get("sourceUrl").asText()).startsWith("file:");
        assertThat(json.get("rates").size()).isEqualTo(5);
        var channel = ManagedChannelBuilder.forAddress("127.0.0.1",grpc.port()).usePlaintext().build();
        try {
            var stub = RateCollectionGrpc.newBlockingStub(channel).withDeadlineAfter(5,TimeUnit.SECONDS);
            var reply = stub.collect(CollectRequest.newBuilder().setDate("2024-03-05").build());
            assertThat(reply.getRatesCount()).isEqualTo(5);
            for (int i=0;i<5;i++) {
                var rate = reply.getRates(i);
                assertThat(rate.getCurrency()).isEqualTo(json.get("rates").get(i).get("currency").asText());
                assertThat(new BigDecimal(rate.getRate())).isEqualByComparingTo(json.get("rates").get(i).get("rate").decimalValue());
                assertThat(new BigDecimal(rate.getChangePercent())).isEqualByComparingTo(json.get("rates").get(i).get("changePercent").decimalValue());
            }
            var saved = rest.getForObject("/answer?date=2024-03-05&currency=USD",JsonNode.class);
            assertThat(saved.get(0).get("rate").decimalValue()).isEqualByComparingTo("102");
            assertThat(saved.get(0).get("change").decimalValue()).isEqualByComparingTo("2");
            assertThatThrownBy(() -> stub.collect(CollectRequest.newBuilder().setDate("invalid").build()))
                    .isInstanceOfSatisfying(StatusRuntimeException.class,ex -> assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
            assertThatThrownBy(() -> stub.collect(CollectRequest.newBuilder().setDate("2024-03-06").build()))
                    .isInstanceOfSatisfying(StatusRuntimeException.class,ex -> assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE));
        } finally { channel.shutdownNow(); channel.awaitTermination(3,TimeUnit.SECONDS); }
        verify(client,never()).fetch(any());
    }
}
