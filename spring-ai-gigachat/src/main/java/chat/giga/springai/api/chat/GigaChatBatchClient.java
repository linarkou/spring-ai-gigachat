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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.Assert;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Synchronous access to server-side batch jobs. The caller controls polling and can
 * download a completed job's output via {@link GigaChatApi#downloadFile(String)}.
 */
public final class GigaChatBatchClient {

    private final RestClient client;

    GigaChatBatchClient(RestClient client) {
        this.client = client;
    }

    /** Submit UTF-8 JSONL with a unique id and a request object on each line. */
    public Batch create(Method method, byte[] jsonl) {
        Assert.notNull(method, "Batch method is required");
        Assert.isTrue(jsonl != null && jsonl.length > 0, "JSONL data is required");
        return client.post()
                .uri("/batches?method={method}", method.value)
                .header(HttpHeaders.USER_AGENT, GigaChatApi.USER_AGENT_SPRING_AI_GIGACHAT)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(jsonl)
                .retrieve()
                .requiredBody(Batch.class);
    }

    public List<Batch> list() {
        return query(client.get().uri("/batches"));
    }

    /** An empty result means the query returned no matching job. HTTP errors propagate. */
    public Optional<Batch> get(String id) {
        Assert.hasText(id, "Batch id is required");
        return query(client.get().uri("/batches?batch_id={id}", id)).stream()
                .filter(batch -> id.equals(batch.id()))
                .findFirst();
    }

    private List<Batch> query(RestClient.RequestHeadersSpec<?> request) {
        JsonNode response = request.header(HttpHeaders.USER_AGENT, GigaChatApi.USER_AGENT_SPRING_AI_GIGACHAT)
                .retrieve()
                .requiredBody(JsonNode.class);
        JsonNode jobs = response.isArray() ? response : response.path("batches");
        if (!jobs.isArray()) {
            throw new IllegalStateException("Expected an array of GigaChat batches");
        }
        return Arrays.asList(JsonMapper.shared().treeToValue(jobs, Batch[].class));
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
            @JsonProperty("output_file_id") String outputFileId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RequestCounts(int total, Integer completed, Integer failed) {}
}
