package ru.study.dblab;

import static org.springframework.data.mongodb.core.mapping.FieldType.DECIMAL128;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.springframework.data.domain.Sort.Direction;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.query.Query;
import ru.study.rates.model.Currency;
import ru.study.rates.model.CurrencyRate;

record MongoRates(MongoTemplate mongo) implements RateStore {
    @Document("lab_rate")
    record RateDoc(String date, Currency currency, String name, String effectiveDate, String previousEffectiveDate,
                   @Field(targetType = DECIMAL128) BigDecimal rate,
                   @Field(targetType = DECIMAL128) BigDecimal previousRate,
                   @Field(targetType = DECIMAL128) BigDecimal change,
                   @Field(targetType = DECIMAL128) BigDecimal changePercent, Instant fetchedAt) {
        static RateDoc from(CurrencyRate r) {
            return new RateDoc(r.date().toString(), r.currency(), r.name(), r.effectiveDate().toString(),
                    r.previousEffectiveDate().toString(), r.rate(), r.previousRate(), r.change(),
                    r.changePercent(), r.fetchedAt());
        }

        CurrencyRate toDomain() {
            return new CurrencyRate(LocalDate.parse(date), currency, name, LocalDate.parse(effectiveDate),
                    LocalDate.parse(previousEffectiveDate), rate, previousRate, change, changePercent, fetchedAt);
        }
    }

    void createIndex() {
        mongo.indexOps(RateDoc.class).ensureIndex(
                new Index().on("date", Direction.ASC).on("currency", Direction.ASC).unique());
    }

    @Override public void insert(List<CurrencyRate> rates) {
        mongo.insert(rates.stream().map(RateDoc::from).toList(), RateDoc.class);
    }

    @Override public CurrencyRate find(LocalDate date, Currency currency) {
        var filter = where("date").is(date.toString()).and("currency").is(currency);
        return Objects.requireNonNull(mongo.findOne(query(filter), RateDoc.class)).toDomain();
    }

    @Override public List<CurrencyRate> day(LocalDate date) {
        return mongo.find(query(where("date").is(date.toString())), RateDoc.class)
                .stream().map(RateDoc::toDomain).toList();
    }

    @Override public long count() {
        return mongo.count(new Query(), RateDoc.class);
    }
}
