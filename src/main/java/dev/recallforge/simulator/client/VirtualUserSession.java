package dev.recallforge.simulator.client;

import org.springframework.web.client.RestClient;

public class VirtualUserSession {

    private final String virtualUserId;
    private final RestClient restClient;

    public VirtualUserSession(
            String virtualUserId,
            RestClient restClient) {

        this.virtualUserId = virtualUserId;
        this.restClient = restClient;
    }

    public String getVirtualUserId() {
        return virtualUserId;
    }

    public RestClient getRestClient() {
        return restClient;
    }
}