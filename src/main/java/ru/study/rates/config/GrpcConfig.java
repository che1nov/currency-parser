package ru.study.rates.config;

import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.study.rates.grpc.GrpcRateAdapter;
import ru.study.rates.grpc.GrpcServer;
import ru.study.rates.service.RateCollectionService;

@Configuration
@ConditionalOnProperty(name = "grpc.enabled", havingValue = "true")
public class GrpcConfig {
    @Bean(destroyMethod = "close")
    GrpcServer grpcServer(RateCollectionService collector, @Value("${grpc.port:9090}") int port) throws IOException {
        return new GrpcServer(new GrpcRateAdapter(collector), port);
    }
}
