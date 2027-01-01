package dev.recallforge.simulator.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import dev.recallforge.simulator.dto.SimulationRequest;
import dev.recallforge.simulator.engine.AnswerGenerator;
import dev.recallforge.simulator.engine.SimulationEngine;
import dev.recallforge.simulator.model.AnswerStrategy;
import dev.recallforge.simulator.model.SimulationStatus;
import dev.recallforge.simulator.support.RecallForgeTimeStub;
import dev.recallforge.simulator.support.RecallForgeTimeStub.Fault;

/**
 * Whether a session's HTTP client ends with the session. Each client has one
 * selector thread until it has terminated, which takes a moment.
 */
@Timeout(60)
class RecallForgeClientSessionTest {

    private static final String USER = "virtual-user-0001";

    private final RecallForgeTimeStub stub = new RecallForgeTimeStub();
    private final RecallForgeClient client = new RecallForgeClient(
        stub.baseUrl(), RecallForgeTimeStub.SECRET);

    private Set<Thread> before;

    @BeforeEach
    void setUp() {
        before = selectorThreads();
    }

    @AfterEach
    void stop() {
        stub.stop();
    }

    @Test
    void logoutReleasesTheHttpClient() throws Exception {

        var session = client.login(USER);
        client.getDashboard(session);

        // Otherwise the check below would prove nothing.
        assertThat(sessionClients()).hasSize(1);

        client.logout(session);

        assertNoSessionClients();
        assertThat(stub.openSessions()).isZero();
    }

    @ParameterizedTest
    @EnumSource(value = Fault.class, names = "NONE",
        mode = EnumSource.Mode.EXCLUDE)
    void aFailedLogoutReleasesTheHttpClient(Fault fault) throws Exception {

        var session = client.login(USER);
        stub.failOnce("/logout", fault);

        assertThatThrownBy(() -> client.logout(session))
            .isInstanceOf(RuntimeException.class);

        assertNoSessionClients();
    }

    @ParameterizedTest
    @EnumSource(value = Fault.class, names = "NONE",
        mode = EnumSource.Mode.EXCLUDE)
    void aFailedLoginReleasesTheHttpClient(Fault fault) throws Exception {

        stub.failOnce("/login", fault);

        assertThatThrownBy(() -> client.login(USER))
            .isInstanceOf(RuntimeException.class);

        assertNoSessionClients();
    }

    /** The answer may have been saved, so it must not be sent again. */
    @Test
    void aFailedSessionReleasesTheHttpClientAndDoesNotRetry()
            throws Exception {

        var session = client.login(USER);
        client.importStarterPack(session, "Java");
        client.logout(session);

        stub.failOnce("/answer", Fault.LOST_RESPONSE);

        var result = new SimulationEngine(client, new AnswerGenerator()).run(
            USER, new SimulationRequest("Java", 5, AnswerStrategy.GOOD));

        assertThat(result.status()).isEqualTo(SimulationStatus.FAILED);
        assertThat(stub.count("POST /api/reviews/answer")).isEqualTo(1);
        assertThat(stub.openSessions()).isZero();
        assertNoSessionClients();
    }

    @Test
    void sessionsDoNotShareCookies() {

        var a = client.login(USER);
        var b = client.login("virtual-user-0002");

        client.importStarterPack(a, "Java");
        client.logout(b);

        assertThat(client.getDailyQueue(a, "Java").dueCount()).isPositive();
        client.logout(a);

        assertThat(stub.requestsOf("virtual-user-0002")).containsExactly(
            "POST /api/simulation/auth/login", "POST /logout");
    }

    /** Even if RecallForge would start a session for such a request. */
    @Test
    void theSharedClientKeepsNoCookies() throws IOException {

        List<String> cookies = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(
            InetAddress.getLoopbackAddress(), 0), 0);

        server.createContext("/", exchange -> {
            cookies.addAll(exchange.getRequestHeaders()
                .getOrDefault("Cookie", List.of("none")));
            exchange.getResponseHeaders()
                .add("Set-Cookie", "JSESSIONID=shared; Path=/");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();

        try {
            var shared = new RecallForgeClient(
                "http://127.0.0.1:" + server.getAddress().getPort(), "x");
            shared.checkConnection();
            shared.checkConnection();
        } finally {
            server.stop(0);
        }

        assertThat(cookies).containsExactly("none", "none");
    }

    private void assertNoSessionClients() throws InterruptedException {

        long deadline = System.nanoTime() + 5_000_000_000L;

        while (!sessionClients().isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }

        assertThat(sessionClients()).isEmpty();
    }

    private Set<Thread> sessionClients() {
        var threads = new HashSet<>(selectorThreads());
        threads.removeAll(before);
        return threads;
    }

    private static Set<Thread> selectorThreads() {
        return Thread.getAllStackTraces().keySet().stream()
            .filter(thread -> thread.getName()
                .matches("HttpClient-\\d+-SelectorManager"))
            .collect(Collectors.toSet());
    }
}
