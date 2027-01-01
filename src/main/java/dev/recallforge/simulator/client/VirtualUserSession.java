package dev.recallforge.simulator.client;

import java.net.http.HttpClient;

import org.springframework.web.client.RestClient;

/**
 * One user's login, with an HTTP client and cookies of its own. Ended by
 * {@link RecallForgeClient#logout}, which also closes it.
 */
public class VirtualUserSession implements AutoCloseable {

    private final String virtualUserId;
    private final RestClient restClient;
    private final HttpClient httpClient;

    VirtualUserSession(
            String virtualUserId,
            RestClient restClient,
            HttpClient httpClient) {

        this.virtualUserId = virtualUserId;
        this.restClient = restClient;
        this.httpClient = httpClient;
    }

    public String getVirtualUserId() {
        return virtualUserId;
    }

    public RestClient getRestClient() {
        return restClient;
    }

    /**
     * Releases the threads and connections, without logging out. Doesn't
     * wait, and lets a request that is still active finish first.
     */
    @Override
    public void close() {
        httpClient.shutdown();
    }
}
