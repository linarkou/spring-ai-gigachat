/*
 * Copyright 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package chat.giga.springai.api.chat;

import chat.giga.springai.api.chat.completion.CompletionRequest;
import chat.giga.springai.api.chat.embedding.EmbeddingsRequest;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.StreamingHttpOutputMessage;
import org.springframework.util.Assert;
import org.springframework.web.client.DefaultResponseErrorHandler;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MappingIterator;
import tools.jackson.databind.json.JsonMapper;

/** Synchronous batch submission and streaming result consumption. Polling is caller-controlled. */
public final class GigaChatBatchClient {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String USER_AGENT = "Spring-AI-GigaChat";
    private final RestClient client;
    private final ResponseErrorHandler errorHandler;

    public GigaChatBatchClient(RestClient client) {
        this(client, new DefaultResponseErrorHandler());
    }

    public GigaChatBatchClient(RestClient client, ResponseErrorHandler errorHandler) {
        this.client = client;
        this.errorHandler = errorHandler;
    }

    /** Submit chat requests with string IDs "1", "2", ... in argument order. */
    public Batch create(CompletionRequest... requests) {
        return submit(Method.CHAT_COMPLETIONS, requests);
    }

    /** Submit embedding requests with string IDs "1", "2", ... in argument order. */
    public Batch create(EmbeddingsRequest... requests) {
        return submit(Method.EMBEDDINGS, requests);
    }

    private record Line(String id, Object request) {}

    private Batch submit(Method method, Object[] requests) {
        Assert.notEmpty(requests, "At least one request is required");
        Assert.noNullElements(requests, "Batch requests must not contain null");
        return post(method)
                .body((StreamingHttpOutputMessage.Body) output -> {
                    for (int i = 0; i < requests.length; i++) {
                        output.write(JSON.writeValueAsBytes(new Line(Integer.toString(i + 1), requests[i])));
                        output.write('\n');
                    }
                })
                .retrieve()
                .requiredBody(Batch.class);
    }

    /** Submit UTF-8 JSONL with caller-supplied IDs. */
    public Batch create(Method method, byte[] jsonl) {
        Assert.notNull(method, "Batch method is required");
        Assert.isTrue(jsonl != null && jsonl.length > 0, "JSONL data is required");
        return post(method).body(jsonl).retrieve().requiredBody(Batch.class);
    }

    private RestClient.RequestBodySpec post(Method method) {
        return client.post()
                .uri(uri ->
                        uri.path("/batches").queryParam("method", method.value).build())
                .header(HttpHeaders.USER_AGENT, USER_AGENT)
                .contentType(MediaType.APPLICATION_OCTET_STREAM);
    }

    public List<Batch> list() {
        List<Batch> jobs = new ArrayList<>();
        forEachBatch(jobs::add);
        return jobs;
    }

    /** Visit jobs without retaining the entire list. */
    public void forEachBatch(Consumer<Batch> consumer) {
        Assert.notNull(consumer, "Batch consumer is required");
        readBatches(client.get().uri("/batches"), consumer);
    }

    public Optional<Batch> get(String id) {
        Assert.hasText(id, "Batch id is required");
        var request = client.get()
                .uri(uri -> uri.path("/batches").queryParam("batch_id", "{id}").build(id));
        List<Batch> matches = new ArrayList<>(1);
        readBatches(request, batch -> {
            if (matches.isEmpty() && id.equals(batch.id())) {
                matches.add(batch);
            }
        });
        return matches.stream().findFirst();
    }

    private void readBatches(RestClient.RequestHeadersSpec<?> request, Consumer<Batch> consumer) {
        read(request, body -> {
            try (var parser = JSON.createParser(body)) {
                startBatchArray(parser);
                var reader = JSON.readerFor(Batch.class).without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
                while (parser.nextToken() != JsonToken.END_ARRAY) {
                    Assert.state(parser.currentToken() == JsonToken.START_OBJECT, "Expected a GigaChat batch");
                    consumer.accept(reader.readValue(parser));
                }
            }
        });
    }

    // The service may return either a bare array or an object containing "batches".
    private static void startBatchArray(JsonParser parser) {
        if (parser.nextToken() == JsonToken.START_OBJECT) {
            String name;
            while ((name = parser.nextName()) != null) {
                parser.nextToken();
                if ("batches".equals(name)) {
                    break;
                }
                parser.skipChildren();
            }
        }
        Assert.state(parser.currentToken() == JsonToken.START_ARRAY, "Expected an array of GigaChat batches");
    }

    /** Decode one JSONL envelope (id and result or error) at a time, closing the response on exit. */
    public <T> void forEachResult(String outputFileId, Class<T> lineType, Consumer<T> consumer) {
        Assert.hasText(outputFileId, "Output file ID is required");
        Assert.notNull(lineType, "Result line type is required");
        Assert.notNull(consumer, "Result consumer is required");
        read(client.get().uri("/files/{id}/content", outputFileId), body -> {
            try (MappingIterator<T> lines = JSON.readerFor(lineType).readValues(body)) {
                while (lines.hasNextValue()) {
                    consumer.accept(lines.nextValue());
                }
            }
        });
    }

    private void read(RestClient.RequestHeadersSpec<?> request, Consumer<InputStream> reader) {
        request.header(HttpHeaders.USER_AGENT, USER_AGENT).exchange((http, response) -> {
            // exchange bypasses RestClient's default status handlers.
            if (errorHandler.hasError(response)) {
                errorHandler.handleError(http.getURI(), http.getMethod(), response);
            }
            if (response.getStatusCode().isError()) {
                throw response.createException();
            }
            reader.accept(response.getBody());
            return null;
        });
    }

    public enum Method {
        CHAT_COMPLETIONS("chat_completions"),
        EMBEDDINGS("embedder");

        private final String value;

        Method(String value) {
            this.value = value;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Batch(
            String id,
            String method,
            String status,
            @JsonProperty("request_counts") RequestCounts requestCounts,
            @JsonProperty("created_at") long createdAt,
            @JsonProperty("updated_at") long updatedAt,
            @JsonProperty("output_file_id") @Nullable String outputFileId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RequestCounts(
            int total,
            @Nullable Integer completed,
            @Nullable Integer failed) {}
}
