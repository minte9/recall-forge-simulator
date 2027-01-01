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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * A RecallForge with simulated time: its clock rules, and enough scheduling
 * and daily limits to see learning move with the clock. Every review earns
 * 10 XP, a topic is mastered after three good reviews, and its memory score is
 * its last score. Java and Git have the same number of topics; Git's IDs start
 * at 1001.
 *
 * Requests are handled at the same time, except those of the same user. Every
 * login gets a session of its own, which ends at logout.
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
    private final ExecutorService handlers = Executors.newCachedThreadPool(
        Thread.ofPlatform().daemon().name("recallforge-stub-", 1).factory());

    private final Map<String, User> users = new ConcurrentHashMap<>();
    private final Map<String, List<String>> requestsByUser =
        new ConcurrentHashMap<>();

    /** User IDs by session cookie. */
    private final Map<String, String> sessions = new ConcurrentHashMap<>();
    private final AtomicInteger logins = new AtomicInteger();

    private volatile ZoneId zone;
    private volatile int topicsPerUser;
    private volatile int dailyLimit;
    private volatile BiFunction<String, String, Fault> onRequest;

    /** Only used while holding its lock. */
    private static class User {
        Duration offset;
        OffsetDateTime latestReview;
        final Map<Integer, LocalDate> dueDates = new HashMap<>();
        final Map<LocalDate, Integer> reviewsPerDay = new HashMap<>();
        final Map<Integer, Double> scores = new HashMap<>();
        final Map<Integer, Integer> streaks = new HashMap<>();
        final Map<String, Integer> reviews = new HashMap<>();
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
        server.setExecutor(handlers);
        server.start();
    }

    public void reset() {
        requests.clear();
        users.clear();
        requestsByUser.clear();
        sessions.clear();
        zone = ZoneOffset.UTC;
        topicsPerUser = 100;
        dailyLimit = 20;
        onRequest = (user, request) -> Fault.NONE;
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void stop() {
        server.stop(0);
        handlers.shutdownNow();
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

    /**
     * Runs before each request, given as "METHOD /path", on the thread that
     * handles it. No user is locked, so it may wait for other requests.
     */
    public void onRequest(Function<String, Fault> action) {
        onRequest = (user, request) -> action.apply(request);
    }

    /** Also gets the ID of the user, null if the request has none. */
    public void onUserRequest(BiFunction<String, String, Fault> action) {
        onRequest = action;
    }

    /** The first request with this ending gets the fault, later ones don't. */
    public void failOnce(String ending, Fault fault) {
        AtomicBoolean used = new AtomicBoolean();
        onRequest(request ->
            request.endsWith(ending) && used.compareAndSet(false, true)
                ? fault : Fault.NONE);
    }

    public void createUser(String id) {
        users.computeIfAbsent(id, key -> new User());
    }

    /** What a restart does to the clocks. */
    public void loseClocks() {
        users.values().forEach(user -> {
            synchronized (user) {
                user.offset = null;
            }
        });
    }

    public void setOffset(String id, Duration offset) {
        User user = users.get(id);
        synchronized (user) {
            user.offset = offset;
        }
    }

    public Duration offsetOf(String id) {
        User user = users.get(id);
        synchronized (user) {
            return user.offset;
        }
    }

    /** Reviews per simulated date. */
    public Map<LocalDate, Integer> reviewsOf(String id) {
        User user = users.get(id);
        synchronized (user) {
            return Map.copyOf(user.reviewsPerDay);
        }
    }

    /** What was requested for the user, or with the user's session. */
    public List<String> requestsOf(String id) {
        return List.copyOf(requestsByUser.getOrDefault(id, List.of()));
    }

    /** Logins that were not followed by a logout. */
    public int openSessions() {
        return sessions.size();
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

        String userId = userIdOf(exchange, body);

        requests.add(request);
        if (userId != null) {
            requestsByUser
                .computeIfAbsent(userId, id -> new CopyOnWriteArrayList<>())
                .add(request);
        }

        Fault fault = onRequest.apply(userId, request);

        switch (fault) {
            case LOST_REQUEST -> exchange.close();
            case SERVER_ERROR -> respond(exchange, 500, null);
            case CONFLICT -> respond(exchange, 409, null);
            default -> {
                Response response =
                    answer(exchange, userId, request, body);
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
            HttpExchange exchange,
            String userId,
            String request,
            String body) {

        String path = exchange.getRequestURI().getPath();

        if (path.startsWith("/api/simulation/")) {

            if (!SECRET.equals(exchange.getRequestHeaders()
                    .getFirst("X-Simulation-Secret"))) {
                return new Response(401, null);
            }
            if (path.startsWith("/api/simulation/time/")) {
                User user = users.get(userId);
                if (user == null) {
                    return new Response(404, null);
                }
                synchronized (user) {
                    return answerTime(userId, user, request, body);
                }
            }

            createUser(userId);

            if (path.endsWith("/login")) {
                String session = userId + "." + logins.incrementAndGet();
                sessions.put(session, userId);
                exchange.getResponseHeaders()
                    .add("Set-Cookie", "JSESSIONID=" + session + "; Path=/");
                return new Response(200, "{\"authenticated\":true}");
            }
            return new Response(200, "{\"virtualUserId\":\"" + userId + "\"}");
        }

        String query = exchange.getRequestURI().getQuery();
        String category = query != null && query.contains("category=Git")
            ? "Git" : "Java";

        if (userId == null) {
            return new Response(401, null);
        }

        if (request.equals("POST /logout")) {
            sessions.remove(sessionOf(exchange));
            return new Response(302, null);
        }

        User user = users.get(userId);

        synchronized (user) {
            return answerLearning(user, category, request, body);
        }
    }

    private Response answerTime(
            String id, User user, String request, String body) {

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
            User user, String category, String request, String body) {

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
            if (!date.isAfter(today) && categoryOf(topic).equals(category)) {
                due.add(topic);
            }
        });

        return switch (request) {
            case "GET /api/starter-packs/rows" ->
                new Response(200, "[[\"Java\",\"Git\"]]");
            case "GET /api/starter-packs/topic-counts" ->
                new Response(200, "{\"Java\":%1$d,\"Git\":%1$d}"
                    .formatted(topicsPerUser));
            case "GET /api/dashboard" ->
                new Response(200, dashboard(user, category, today));
            case "GET /api/topics" -> new Response(200, topics(user));
            case "POST /api/starter-packs/Java/import",
                 "POST /api/starter-packs/Git/import" -> {
                int first = request.contains("Git") ? 1001 : 1;
                for (int i = 0; i < topicsPerUser; i++) {
                    user.dueDates.put(first + i, today);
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
                user.scores.put(topic, score);
                user.streaks.merge(topic, score > 0.7 ? 1 : 0, Integer::sum);
                user.reviews.merge(categoryOf(topic), 1, Integer::sum);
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
            default -> request.endsWith("/feedback-history")
                ? new Response(200, "[]")
                : new Response(404, null);
        };
    }

    private static String categoryOf(int topic) {
        return topic > 1000 ? "Git" : "Java";
    }

    private static String dashboard(
            User user, String category, LocalDate today) {

        int total = 0;
        int due = 0;
        int retained = 0;
        int mastered = 0;
        int box3Plus = 0;

        for (var entry : user.dueDates.entrySet()) {

            int topic = entry.getKey();

            if (!categoryOf(topic).equals(category)) {
                continue;
            }

            total++;

            if (!entry.getValue().isAfter(today)) {
                due++;
            } else if (user.scores.get(topic) > 0.7) {
                retained++;
                mastered += user.streaks.get(topic) >= 3 ? 1 : 0;
                box3Plus += user.streaks.get(topic) >= 2 ? 1 : 0;
            }
        }

        int streak = 0;
        while (user.reviewsPerDay.containsKey(today.minusDays(streak))) {
            streak++;
        }

        return """
            {"dueNow":%d,"totalTopics":%d,"weakAreas":[],"reward":{
             "streakDays":%d,"reviewedTopics":%d,"masteredTopics":%d,
             "box3PlusTopics":%d,"xp":{"total":%d,"level":0}}}
            """.formatted(due, total, streak, retained, mastered, box3Plus,
                10 * user.reviews.getOrDefault(category, 0));
    }

    private static String topics(User user) {

        return user.dueDates.entrySet().stream()
            .map(entry -> """
                {"id":%d,"title":"Topic","memoryScore":%s,
                 "nextReviewAt":"%sT00:00:00Z","reviewStreak":0}
                """.formatted(
                    entry.getKey(),
                    user.scores.getOrDefault(entry.getKey(), 0.6),
                    entry.getValue()))
            .collect(Collectors.joining(",", "[", "]"));
    }

    private String userIdOf(HttpExchange exchange, String body) {

        String path = exchange.getRequestURI().getPath();

        if (path.startsWith("/api/simulation/time/")) {
            return path.split("/")[4];
        }
        if (path.startsWith("/api/simulation/")) {
            return JsonPath.read(body, "$.virtualUserId");
        }

        String session = sessionOf(exchange);

        return session == null ? null : sessions.get(session);
    }

    private static String sessionOf(HttpExchange exchange) {

        String cookie = exchange.getRequestHeaders().getFirst("Cookie");

        return cookie == null ? null
            : cookie.replaceAll(".*JSESSIONID=\"?([^;\"]+).*", "$1");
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
