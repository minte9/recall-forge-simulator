package dev.recallforge.simulator.support;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * A RecallForge with simulated time: its clock rules, and enough scheduling
 * and daily limits to see learning move with the clock. Every review earns
 * 10 XP. The server handles one request at a time.
 */
public class RecallForgeTimeStub {

    public static final String SECRET = "test-secret";

    /** What goes wrong with a request, instead of or after handling it. */
    public enum Fault {
        NONE,
        /** The connection breaks and nothing was done. */
        LOST_REQUEST,
        /** It was done, but the connection breaks before the response. */
        LOST_RESPONSE,
        SERVER_ERROR,
        CONFLICT
    }

    public final List<String> requests = new CopyOnWriteArrayList<>();

    private final HttpServer server;
    private final Map<String, User> users = new HashMap<>();

    private volatile ZoneId zone;
    private volatile int topicsPerUser;
    private volatile int dailyLimit;
    private volatile Function<String, Fault> onRequest;

    private static class User {
        Duration offset;
        OffsetDateTime latestReview;
        final Map<Integer, LocalDate> dueDates = new HashMap<>();
        final Map<LocalDate, Integer> reviewsPerDay = new HashMap<>();
    }

    public RecallForgeTimeStub() {
        try {
            server = HttpServer.create(new InetSocketAddress(
                InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        reset();
        server.createContext("/", this::handle);
        server.start();
    }

    public void reset() {
        requests.clear();
        users.clear();
        zone = ZoneOffset.UTC;
        topicsPerUser = 100;
        dailyLimit = 20;
        onRequest = request -> Fault.NONE;
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void stop() {
        server.stop(0);
    }

    public void inZone(String id) {
        zone = ZoneId.of(id);
    }

    public void withTopicsPerUser(int count) {
        topicsPerUser = count;
    }

    public void withDailyLimit(int limit) {
        dailyLimit = limit;
    }

    /** Runs before each request, given as "METHOD /path". */
    public void onRequest(Function<String, Fault> action) {
        onRequest = action;
    }

    /** The first request with this ending gets the fault, later ones don't. */
    public void failOnce(String ending, Fault fault) {
        boolean[] used = {false};
        onRequest = request -> {
            if (used[0] || !request.endsWith(ending)) {
                return Fault.NONE;
            }
            used[0] = true;
            return fault;
        };
    }

    public void createUser(String id) {
        users.computeIfAbsent(id, key -> new User());
    }

    /** What a restart does to the clocks. */
    public void loseClocks() {
        users.values().forEach(user -> user.offset = null);
    }

    public void setOffset(String id, Duration offset) {
        users.get(id).offset = offset;
    }

    public Duration offsetOf(String id) {
        return users.get(id).offset;
    }

    /** Reviews per simulated date. */
    public Map<LocalDate, Integer> reviewsOf(String id) {
        return users.get(id).reviewsPerDay;
    }

    public long count(String request) {
        return requests.stream().filter(request::equals).count();
    }

    private void handle(HttpExchange exchange) throws IOException {

        String body = new String(
            exchange.getRequestBody().readAllBytes(),
            StandardCharsets.UTF_8);
        String request = exchange.getRequestMethod() + " "
            + exchange.getRequestURI().getPath();

        requests.add(request);

        Fault fault = onRequest.apply(request);

        switch (fault) {
            case LOST_REQUEST -> exchange.close();
            case SERVER_ERROR -> respond(exchange, 500, null);
            case CONFLICT -> respond(exchange, 409, null);
            default -> {
                Response response = answer(exchange, request, body);
                if (fault == Fault.LOST_RESPONSE) {
                    exchange.close();
                } else {
                    respond(exchange, response.status(), response.json());
                }
            }
        }
    }

    private record Response(int status, String json) {}

    private Response answer(
            HttpExchange exchange, String request, String body) {

        String path = exchange.getRequestURI().getPath();

        if (path.startsWith("/api/simulation/")) {

            if (!SECRET.equals(exchange.getRequestHeaders()
                    .getFirst("X-Simulation-Secret"))) {
                return new Response(401, null);
            }
            if (path.startsWith("/api/simulation/time/")) {
                return answerTime(path.split("/")[4], request, body);
            }

            String id = JsonPath.read(body, "$.virtualUserId");
            createUser(id);

            if (path.endsWith("/login")) {
                exchange.getResponseHeaders()
                    .add("Set-Cookie", "JSESSIONID=" + id + "; Path=/");
                return new Response(200, "{\"authenticated\":true}");
            }
            return new Response(200, "{\"virtualUserId\":\"" + id + "\"}");
        }

        return answerLearning(sessionUser(exchange), request, body);
    }

    private Response answerTime(String id, String request, String body) {

        User user = users.get(id);

        if (user == null) {
            return new Response(404, null);
        }

        Instant realTime = Instant.now();
        boolean lost = user.offset == null
            && user.latestReview != null
            && user.latestReview.toInstant().isAfter(realTime);

        if (request.endsWith("/advance-to")) {

            Instant target = OffsetDateTime
                .parse(JsonPath.<String>read(body, "$.targetTime"))
                .toInstant();
            Instant earliest = user.offset != null
                ? realTime.plus(user.offset)
                : lost ? user.latestReview.toInstant() : realTime;

            if (target.isBefore(earliest)) {
                return new Response(409, null);
            }
            user.offset = Duration.between(realTime, target);

        } else if (lost) {

            return new Response(409, null);

        } else {

            if (user.offset == null) {
                user.offset = Duration.ZERO;
            }
            if (request.endsWith("/advance-by")) {
                user.offset = user.offset.plus(Duration.parse(
                    JsonPath.<String>read(body, "$.duration")));
            }
        }

        return new Response(200, """
            {"virtualUserId":"%s","realTime":"%s",
             "simulatedTime":"%s","offset":"%s"}
            """.formatted(id, at(realTime),
                at(realTime.plus(user.offset)), user.offset));
    }

    private Response answerLearning(
            User user, String request, String body) {

        if (user == null) {
            return new Response(401, null);
        }

        if (request.equals("POST /logout")) {
            return new Response(302, null);
        }

        Instant realTime = Instant.now();

        if (user.offset == null) {
            if (user.latestReview != null
                    && user.latestReview.toInstant().isAfter(realTime)) {
                return new Response(409, null);
            }
            user.offset = Duration.ZERO;
        }

        OffsetDateTime now = at(realTime.plus(user.offset));
        LocalDate today = now.toLocalDate();
        List<Integer> due = new ArrayList<>();
        user.dueDates.forEach((topic, date) -> {
            if (!date.isAfter(today)) {
                due.add(topic);
            }
        });

        return switch (request) {
            case "GET /api/starter-packs/rows" ->
                new Response(200, "[[\"Java\"]]");
            case "GET /api/starter-packs/topic-counts" ->
                new Response(200, "{\"Java\":" + topicsPerUser + "}");
            case "GET /api/dashboard" -> new Response(200, "{}");
            case "POST /api/starter-packs/Java/import" -> {
                for (int i = 1; i <= topicsPerUser; i++) {
                    user.dueDates.put(i, today);
                }
                yield new Response(204, null);
            }
            case "GET /api/reviews/queue/today" -> new Response(200, """
                {"dueCount":%d,"nextReviewAt":null,"doneForToday":%b}
                """.formatted(due.size(), due.isEmpty()));
            case "POST /api/reviews/start" -> new Response(200, """
                {"topicId":%d,"topicTitle":"Topic","question":"Q",
                 "done":false,"message":null,"forcePractice":false,
                 "reviewMode":"RECALL"}
                """.formatted(due.getFirst()));
            case "POST /api/reviews/answer" -> {
                if (user.reviewsPerDay.getOrDefault(today, 0)
                        >= dailyLimit) {
                    yield new Response(429, "Review limit reached");
                }
                user.reviewsPerDay.merge(today, 1, Integer::sum);
                user.latestReview = now;

                String marker = JsonPath.read(body, "$.userAnswer");
                double score = switch (marker) {
                    case "SIMULATED_PERFECT" -> 1.0;
                    case "SIMULATED_GOOD" -> 0.8;
                    default -> 0.3;
                };
                int topic = JsonPath.read(body, "$.topicId");
                user.dueDates.put(topic, today.plusDays(
                    score > 0.9 ? 14 : score > 0.7 ? 7 : 1));

                yield new Response(200, """
                    {"topicId":%d,"topicTitle":"Topic","score":%s,
                     "feedback":"","updateMemoryScore":0.6,
                     "nextReviewAt":"%s","reviewStreak":1,
                     "reward":{"xp":{"awarded":10}},
                     "dueInSubcategory":1,"subcategory":"Core"}
                    """.formatted(topic, score,
                        user.dueDates.get(topic).atStartOfDay()));
            }
            default -> new Response(404, null);
        };
    }

    private User sessionUser(HttpExchange exchange) {

        String cookie = exchange.getRequestHeaders().getFirst("Cookie");

        return cookie == null ? null : users.get(
            cookie.replaceAll(".*JSESSIONID=\"?([^;\"]+).*", "$1"));
    }

    private OffsetDateTime at(Instant instant) {
        return instant.atZone(zone).toOffsetDateTime();
    }

    private void respond(HttpExchange exchange, int status, String body)
            throws IOException {

        try (exchange) {
            if (body == null) {
                exchange.sendResponseHeaders(status, -1);
                return;
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders()
                .add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
