package ru.study.rates.service;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Scope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One named operation in both the trace and the local timing log. */
public final class Stage implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(Stage.class);
    private final String name;
    private final long start = System.nanoTime();
    private final Span span;
    private final Scope scope;

    public Stage(String name) {
        this.name = name;
        span = GlobalOpenTelemetry.getTracer("currency-parser").spanBuilder(name).startSpan();
        scope = span.makeCurrent();
    }

    @Override public void close() {
        try {
            log.debug("stage={} durationUs={} traceId={} spanId={}", name,
                    (System.nanoTime() - start) / 1000, span.getSpanContext().getTraceId(),
                    span.getSpanContext().getSpanId());
        } finally {
            scope.close();
            span.end();
        }
    }
}
