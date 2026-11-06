package com.quantlink.fin.agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentServerTest {
    @TempDir
    Path temp;

    @Test
    void exposesHealthAndControllableInstance() throws Exception {
        AgentConfig.Instance instance = new AgentConfig.Instance(
            "test", "s1", "v0.1.0", "sleep 30", temp.toString(), false);
        AgentConfig.Config config = new AgentConfig.Config(
            "127.0.0.1", 0, "secret", "", "", "", 60, Map.of("test", instance));
        ProcessManager processes = new ProcessManager(config.instances(), temp.resolve("logs"));
        try (AgentServer server = new AgentServer(config, processes)) {
            server.start();
            HttpClient http = HttpClient.newHttpClient();
            String base = "http://127.0.0.1:" + server.port();

            HttpResponse<String> health = http.send(HttpRequest.newBuilder()
                .uri(URI.create(base + "/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            assertEquals(200, health.statusCode());
            assertTrue(health.body().contains("\"status\":\"UP\""));

            HttpResponse<String> unauthorized = http.send(HttpRequest.newBuilder()
                .uri(URI.create(base + "/instances/test/start"))
                .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
            assertEquals(401, unauthorized.statusCode());

            HttpResponse<String> started = http.send(HttpRequest.newBuilder()
                .uri(URI.create(base + "/instances/test/start"))
                .header("X-Agent-Token", "secret")
                .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
            assertEquals(200, started.statusCode());
            assertTrue(started.body().contains("\"status\":\"UP\""));

            HttpResponse<String> list = http.send(HttpRequest.newBuilder()
                .uri(URI.create(base + "/instances")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            assertTrue(list.body().contains("\"id\":\"test\""));

            HttpResponse<String> stopped = http.send(HttpRequest.newBuilder()
                .uri(URI.create(base + "/instances/test/stop"))
                .header("X-Agent-Token", "secret")
                .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
            assertEquals(200, stopped.statusCode());
            assertTrue(stopped.body().contains("\"status\":\"STOPPED\""));
        } finally {
            processes.close();
        }
    }
}
