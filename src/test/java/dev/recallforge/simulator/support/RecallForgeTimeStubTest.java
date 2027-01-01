package dev.recallforge.simulator.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import dev.recallforge.simulator.client.RecallForgeClient;
import dev.recallforge.simulator.support.RecallForgeTimeStub.Fault;

/** Without this, tests of concurrent users could pass one after the other. */
@Timeout(60)
class RecallForgeTimeStubTest {

    private final RecallForgeTimeStub stub = new RecallForgeTimeStub();

    @AfterEach
    void stop() {
        stub.stop();
    }

    /** No request is answered until all eight are being handled. */
    @Test
    void handlesRequestsAtTheSameTime() {

        var client = new RecallForgeClient(
            stub.baseUrl(), RecallForgeTimeStub.SECRET);
        var barrier = new CyclicBarrier(8);

        stub.onRequest(request -> {
            try {
                barrier.await(10, TimeUnit.SECONDS);
                return Fault.NONE;
            } catch (Exception e) {
                return Fault.SERVER_ERROR;
            }
        });

        var requests = IntStream.range(0, 8)
            .mapToObj(i -> CompletableFuture.runAsync(
                () -> client.createUser("virtual-user-000" + i),
                task -> new Thread(task).start()))
            .toArray(CompletableFuture[]::new);

        CompletableFuture.allOf(requests).orTimeout(20, TimeUnit.SECONDS)
            .join();

        assertThat(stub.requests).hasSize(8);
    }
}
