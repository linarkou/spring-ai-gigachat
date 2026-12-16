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

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class GigaChatBatchClientTest {

    private static final String JOB = """
            {"id":"job","method":"embedder","status":"completed","request_counts":{"total":1,"completed":1},
             "created_at":10,"updated_at":20,"output_file_id":"out","extra":true}
            """;

    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://example.org/v1");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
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
}
