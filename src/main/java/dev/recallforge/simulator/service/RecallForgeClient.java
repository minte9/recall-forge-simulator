package dev.recallforge.simulator.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
public class RecallForgeClient {
    
    private  final RestClient client;

    public RecallForgeClient(
            @Value("${recallforge.base-url}") String baseUrl) {

        this.client = RestClient.builder()
                .baseUrl(baseUrl)
                .build();
    }

    public int checkConnection() {
        return client.get()
                .uri("/login")
                .retrieve()
                .toBodilessEntity()
                .getStatusCode()
                .value();
    }
}
