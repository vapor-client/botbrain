package dev.mcbot;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Asks the Cloudflare brain Worker what to do. Always asynchronous: the server thread never waits on the network. */
final class BrainClient {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private BrainClient() {}

    static CompletableFuture<JsonObject> think(JsonObject payload) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(BrainConfig.url() + "/think"))
                .timeout(Duration.ofSeconds(BrainConfig.timeoutSeconds()))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + BrainConfig.token())
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
                .build();
            return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply(response -> {
                if (response.statusCode() != 200) {
                    throw new CompletionException(new IOException("brain returned HTTP " + response.statusCode()));
                }
                return JsonParser.parseString(response.body()).getAsJsonObject();
            });
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }
}
