package ru.study.rates.grpc;

import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;

public final class GrpcServer implements AutoCloseable {
    private final Server server;
    public GrpcServer(GrpcRateAdapter adapter, int port) throws IOException {
        server = NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", port))
                .maxInboundMessageSize(4096)
                .addService(ServerInterceptors.intercept(adapter, new GrpcCallLog())).build().start();
    }
    public int port() { return server.getPort(); }
    @Override public void close() throws InterruptedException {
        server.shutdown();
        try {
            if (!server.awaitTermination(20, TimeUnit.SECONDS)) {
                server.shutdownNow(); server.awaitTermination(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException ex) {
            server.shutdownNow(); Thread.currentThread().interrupt(); throw ex;
        }
    }
}
