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

import chat.giga.springai.api.GigaChatApiProperties;
import chat.giga.springai.api.HttpClientUtils;
import chat.giga.springai.api.auth.bearer.GigaAuthToken;
import chat.giga.springai.api.auth.bearer.GigaChatBearerAuthApi;
import chat.giga.springai.api.auth.bearer.GigaChatOAuthClient;
import chat.giga.springai.api.chat.GigaChatBatchClient;
import org.springframework.ai.retry.RetryUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestClient;

@AutoConfiguration(after = GigaChatApiAutoConfiguration.class)
@ConditionalOnClass(GigaChatBatchClient.class)
@ConditionalOnBean({GigaChatApiProperties.class, GigaAuthToken.class})
public class GigaChatBatchAutoConfiguration {

    @Bean
    @Lazy
    @ConditionalOnMissingBean
    GigaChatBatchClient gigaChatBatchClient(
            GigaChatApiProperties properties,
            GigaAuthToken token,
            ObjectProvider<RestClient.Builder> builders,
            ObjectProvider<ResponseErrorHandler> handlers,
            ObjectProvider<SslBundles> bundles) {
        var tls = GigaChatApiAutoConfiguration.resolveTls(properties, bundles);
        var auth = properties.getAuth();
        var internal = properties.getInternal();
        var ssl =
                HttpClientUtils.buildSslFactory(tls.keyManagerFactory(), tls.trustManagerFactory(), auth.isUnsafeSsl());
        var factory =
                new JdkClientHttpRequestFactory(HttpClientUtils.buildHttpClient(ssl, internal.getConnectTimeout()));
        if (internal.getReadTimeout() != null) {
            factory.setReadTimeout(internal.getReadTimeout());
        }

        var builder = builders.getIfAvailable(RestClient::builder).clone();
        if (auth.isBearerAuth()) {
            var oauth = new GigaChatOAuthClient(properties, builder, null, tls.trustManagerFactory(), token);
            var bearer = new GigaChatBearerAuthApi(oauth);
            // A request interceptor would buffer the entire JSONL upload.
            builder.requestInitializer(request -> request.getHeaders().setBearerAuth(bearer.getValue()));
        }
        var handler = handlers.getIfAvailable(() -> RetryUtils.DEFAULT_RESPONSE_ERROR_HANDLER);
        var client = builder.baseUrl(properties.getBaseUrl())
                .requestFactory(factory)
                .defaultStatusHandler(handler)
                .build();
        return new GigaChatBatchClient(client, handler);
    }
}
