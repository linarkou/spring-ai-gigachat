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

package chat.giga.springai.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import chat.giga.springai.api.GigaChatApiProperties;
import chat.giga.springai.api.auth.GigaChatApiScope;
import chat.giga.springai.api.auth.bearer.GigaAuthToken;
import chat.giga.springai.api.auth.bearer.SimpleGigaAuthToken;
import chat.giga.springai.api.chat.GigaChatApi;
import chat.giga.springai.api.chat.GigaChatBatchClient;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;

class GigaChatBatchAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(GigaChatBatchAutoConfiguration.class))
            .withBean(GigaChatApiProperties.class, GigaChatApiProperties::new)
            .withBean(GigaAuthToken.class, () -> new SimpleGigaAuthToken("test"));

    @Test
    void createsBatchClientWithoutChatApi() {
        runner.run(context ->
                assertThat(context).hasSingleBean(GigaChatBatchClient.class).doesNotHaveBean(GigaChatApi.class));
    }

    @Test
    void backsOffForUserBean() {
        var custom = new GigaChatBatchClient(RestClient.create());
        runner.withBean(GigaChatBatchClient.class, () -> custom)
                .run(context ->
                        assertThat(context.getBean(GigaChatBatchClient.class)).isSameAs(custom));
    }

    @Test
    void registersBatchConfiguration() {
        assertThat(ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader())
                        .getCandidates())
                .contains(GigaChatBatchAutoConfiguration.class.getName());
    }

    @Test
    void authenticatesBatchRequestsWithoutChatApi() throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var authorization = new AtomicReference<String>();
        server.createContext("/oauth", exchange -> {
            try {
                var body = "{\"access_token\":\"test-token\",\"expires_at\":4102444800000}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            } finally {
                exchange.close();
            }
        });
        server.createContext("/v1/batches", exchange -> {
            try {
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.sendResponseHeaders(200, 2);
                exchange.getResponseBody().write("[]".getBytes(StandardCharsets.UTF_8));
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            String host = "http://127.0.0.1:" + server.getAddress().getPort();
            runner.run(context -> {
                var properties = context.getBean(GigaChatApiProperties.class);
                properties.setBaseUrl(host + "/v1/");
                properties.getAuth().getBearer().setUrl(host + "/oauth");
                properties.getAuth().getBearer().setApiKey("test");
                properties.getAuth().setScope(GigaChatApiScope.GIGACHAT_API_PERS);
                assertThat(context.getBean(GigaChatBatchClient.class).list()).isEmpty();
                assertThat(authorization.get()).isEqualTo("Bearer test-token");
            });
        } finally {
            server.stop(0);
        }
    }
}
