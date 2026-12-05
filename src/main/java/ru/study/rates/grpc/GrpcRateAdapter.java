package ru.study.rates.grpc;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.study.rates.domain.SourceException;
import ru.study.rates.grpc.generated.CollectReply;
import ru.study.rates.grpc.generated.CollectRequest;
import ru.study.rates.grpc.generated.Rate;
import ru.study.rates.grpc.generated.RateCollectionGrpc;
import ru.study.rates.service.CollectionBusyException;
import ru.study.rates.service.RateCollectionService;

public final class GrpcRateAdapter extends RateCollectionGrpc.RateCollectionImplBase {
    private static final Logger log = LoggerFactory.getLogger(GrpcRateAdapter.class);
    private final RateCollectionService collector;
    public GrpcRateAdapter(RateCollectionService collector) { this.collector = collector; }

    @Override public void collect(CollectRequest request, StreamObserver<CollectReply> response) {
        try {
            var date = request.getDate().isBlank() ? collector.today() : LocalDate.parse(request.getDate());
            var rates = collector.collect(date, null);
            var reply = CollectReply.newBuilder().setDate(date.toString()).setSource(collector.sourceDescription());
            rates.forEach(rate -> reply.addRates(Rate.newBuilder()
                    .setCurrency(rate.currency().name()).setName(rate.name()).setRate(rate.rate().toPlainString())
                    .setPreviousRate(rate.previousRate().toPlainString()).setChange(rate.change().toPlainString())
                    .setChangePercent(rate.changePercent().toPlainString()).setEffectiveDate(rate.effectiveDate().toString())
                    .setPreviousEffectiveDate(rate.previousEffectiveDate().toString()).setFetchedAt(rate.fetchedAt().toString())));
            response.onNext(reply.build());
            response.onCompleted();
        } catch (IllegalArgumentException | DateTimeParseException ex) {
            response.onError(Status.INVALID_ARGUMENT.withDescription("Некорректная дата; формат YYYY-MM-DD").asRuntimeException());
        } catch (CollectionBusyException ex) {
            response.onError(Status.RESOURCE_EXHAUSTED.withDescription("Другой сбор уже выполняется").asRuntimeException());
        } catch (SourceException ex) {
            response.onError(Status.UNAVAILABLE.withDescription(ex.getMessage()).asRuntimeException());
        } catch (RuntimeException ex) {
            log.error("gRPC collection failed", ex);
            response.onError(Status.INTERNAL.withDescription("Не удалось сохранить результат").asRuntimeException());
        }
    }
}
