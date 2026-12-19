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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import chat.giga.springai.api.chat.completion.CompletionRequest;
import chat.giga.springai.api.chat.embedding.EmbeddingsRequest;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class GigaChatBatchClientTest {

    private static final String JOB = """
        {"id":"job","method":"embedder","status":"completed","request_counts":{"total":1,"completed":1},
         "created_at":10,"updated_at":20,"output_file_id":"out","extra":true}
        """;

    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://example.org/v1/");
    private final MockRestServiceServer server =
            MockRestServiceServer.bindTo(builder).build();
    private final GigaChatBatchClient batches = new GigaChatBatchClient(builder.build());

    @Test
    void submitsRawJsonlWithoutPolling() {
        byte[] data = """
            {"id":"1","request":{"model":"Embeddings","input":["текст"]}}
            """.getBytes(StandardCharsets.UTF_8);
        server.expect(requestTo("https://example.org/v1/batches?method=embedder"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_OCTET_STREAM))
                .andExpect(content().bytes(data))
                .andRespond(withSuccess(JOB, MediaType.APPLICATION_JSON));

        var job = batches.create(GigaChatBatchClient.Method.EMBEDDINGS, data);
        assertThat(job.requestCounts().completed()).isEqualTo(1);
        assertThat(job.outputFileId()).isEqualTo("out");
        server.verify();
    }

    @Test
    void readsWrappedAndBareLists() {
        server.expect(requestTo("https://example.org/v1/batches"))
                .andRespond(withSuccess("{\"batches\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://example.org/v1/batches?batch_id=job"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("[" + JOB + "]", MediaType.APPLICATION_JSON));

        assertThat(batches.list()).isEmpty();
        assertThat(batches.get("job").orElseThrow().status()).isEqualTo("completed");
        server.verify();
    }

    @Test
    void rejectsEmptyInputBeforeSending() {
        assertThatThrownBy(() -> batches.create(GigaChatBatchClient.Method.CHAT_COMPLETIONS, new byte[0]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> batches.get(" ")).isInstanceOf(IllegalArgumentException.class);
        server.verify();
    }

    private static RequestMatcher jsonLines(String expected) {
        return request -> {
            var json = JsonMapper.shared();
            String body = ((MockClientHttpRequest) request).getBodyAsString(StandardCharsets.UTF_8);
            assertThat(body.lines().map(json::readTree).toList())
                    .isEqualTo(expected.lines().map(json::readTree).toList());
        };
    }

    @Test
    void submitsTypedEmbeddingRequestsAsSeparateLines() {
        var request = new EmbeddingsRequest("Embeddings", List.of("текст"));
        server.expect(requestTo("https://example.org/v1/batches?method=embedder"))
                .andExpect(jsonLines("""
                    {"id":"1","request":{"model":"Embeddings","input":["текст"]}}
                    {"id":"2","request":{"model":"Embeddings","input":["текст"]}}
                    """))
                .andRespond(withSuccess(JOB, MediaType.APPLICATION_JSON));
        assertThat(batches.create(request, request).id()).isEqualTo("job");
        server.verify();
    }

    @Test
    void submitsChatWithEscapedNewline() {
        var request = CompletionRequest.builder()
                .model("GigaChat")
                .messages(List.of(new CompletionRequest.Message(CompletionRequest.Role.user, "a\nb")))
                .build();
        server.expect(requestTo("https://example.org/v1/batches?method=chat_completions"))
                .andExpect(jsonLines("""
                    {"id":"1","request":{"model":"GigaChat","messages":[{"role":"user","content":"a\\nb"}],"stream":false}}
                    """))
                .andRespond(withSuccess(JOB, MediaType.APPLICATION_JSON));
        batches.create(request);
        server.verify();
    }

    @Test
    void rejectsEmptyAndNullTypedInput() {
        assertThatThrownBy(() -> batches.create(new CompletionRequest[0])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> batches.create(new EmbeddingsRequest(), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void readsWrappedJobsAndEscapesQueryValues() {
        server.expect(requestTo("https://example.org/v1/batches"))
                .andRespond(withSuccess(
                        "{\"other\":[{}],\"batches\":[" + JOB + "," + JOB.replace("job", "second") + "]}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://example.org/v1/batches?batch_id=a%26b%2Bc"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        var ids = new ArrayList<String>();
        batches.forEachBatch(job -> ids.add(job.id()));
        assertThat(ids).containsExactly("job", "second");
        assertThat(batches.get("a&b+c")).isEmpty();
        server.verify();
    }

    @Test
    void streamsSuccessAndErrorEnvelopes() {
        server.expect(requestTo("https://example.org/v1/files/out/content"))
                .andRespond(withSuccess("""
                    {"id":"1","result":{"choices":[]}}
                    {"id":"2","error":{"status":400,"message":"No such model"}}
                    """, MediaType.APPLICATION_OCTET_STREAM));
        var results = new ArrayList<JsonNode>();
        batches.forEachResult("out", JsonNode.class, results::add);
        assertThat(results).hasSize(2);
        assertThat(results.get(0).path("result").has("choices")).isTrue();
        assertThat(results.get(1).path("error").path("status").asInt()).isEqualTo(400);
        server.verify();
    }

    @Test
    void closesResponseWithoutReadingWholeFileWhenConsumerStops() {
        var closed = new AtomicBoolean();
        var input = new ByteArrayInputStream("{\"id\":\"1\"}\n".repeat(10000).getBytes(StandardCharsets.UTF_8)) {
            @Override
            public void close() {
                closed.set(true);
            }
        };
        server.expect(requestTo("https://example.org/v1/files/out/content"))
                .andRespond(request -> new MockClientHttpResponse(input, HttpStatus.OK));
        var stop = new IllegalStateException("stop");
        assertThatThrownBy(() -> batches.forEachResult("out", JsonNode.class, line -> {
                    assertThat(input.available()).isPositive();
                    throw stop;
                }))
                .isSameAs(stop);
        assertThat(closed).isTrue();
        server.verify();
    }

    @Test
    void doesNotTreatHttpErrorsAsResultLines() {
        server.expect(requestTo("https://example.org/v1/files/out/content"))
                .andRespond(request ->
                        new MockClientHttpResponse("{}".getBytes(StandardCharsets.UTF_8), HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> batches.forEachResult("out", JsonNode.class, line -> {
                    throw new AssertionError("unexpected callback");
                }))
                .isInstanceOf(RestClientResponseException.class);
        server.verify();
    }
}
