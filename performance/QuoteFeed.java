import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.Headers;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.Executors;

/** Controlled XML feed. Never sends traffic to the Bank of Russia. */
public class QuoteFeed {
    public static void main(String[] args) throws Exception {
        var template = Files.readString(Path.of("performance/quotes.xml"));
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 18121), 32);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.createContext("/snapshot", exchange -> {
            var otel = GlobalOpenTelemetry.get();
            Context parent = otel.getPropagators().getTextMapPropagator().extract(
                    Context.current(), exchange.getRequestHeaders(), new TextMapGetter<Headers>() {
                        public Iterable<String> keys(Headers h) { return h.keySet(); }
                        public String get(Headers h, String key) { return h.getFirst(key); }
                    });
            var span = otel.getTracer("quote-feed").spanBuilder("feed.snapshot").setParent(parent).startSpan();
            try (exchange; var scope = span.makeCurrent()) {
                var query = exchange.getRequestURI().getQuery();
                var date = LocalDate.parse(query.substring("date_req=".length()),
                        DateTimeFormatter.ofPattern("dd/MM/uuuu"));
                String xml = date.equals(LocalDate.of(2024, 2, 1)) ? "<ValCurs/>" :
                        template.replace("05.03.2024", date.format(DateTimeFormatter.ofPattern("dd.MM.uuuu")));
                byte[] body = xml.getBytes(StandardCharsets.UTF_8);
                try {
                    Thread.sleep(12);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return;
                }
                exchange.getResponseHeaders().set("Content-Type", "application/xml");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            } finally {
                span.end();
            }
        });
        server.start();
    }
}
