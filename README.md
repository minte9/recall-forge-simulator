## 1. Implement the first RecallForge client

Start with something very simple: establish communication between the two applications.

```java
@Component
public class RecallForgeClient {

    private final RestClient client;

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
```

Expose a simple Simulator endpoint:

```java
@RestController
@RequestMapping("/api/simulator")
public class SimulatorController {

    private final RecallForgeClient client;

    public SimulatorController(RecallForgeClient client) {
        this.client = client;
    }

    @GetMapping("/connection")
    public Map<String, Object> connection() {
        return Map.of(
                "recallforgeStatus", client.checkConnection()
        );
    }
}
```

Start both applications on the laptop and test:

```sh
curl http://localhost:9191/api/simulator/connection
```

Expected response:

```json
{
  "recallforgeStatus": 200
}
```

This verifies basic HTTP communication, not authenticated API access.


## 2. Create the GitHub repository

Create an empty repository named recall-forge-simulator.

```sh
cd ~/m9App/m9github/recall-forge-simulator

git init
git add .
git commit -m "Initialize RecallForge Simulator"
git branch -M main

git remote add origin \
    git@github.com:YOUR_USERNAME/recall-forge-simulator.git

git push -u origin main
```

Use a separate Docker Hub image as well:

minte9/recallforge:2.0.0
minte9/recallforge-simulator:0.1.0

