/*
 * Copyright 2025 the original author or authors.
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

package chat.giga.springai.api.auth.bearer;

import chat.giga.springai.api.chat.completion.CompletionRequest;
import chat.giga.springai.api.chat.completion.CompletionResponse;
import chat.giga.springai.api.chat.embedding.EmbeddingsRequest;
import chat.giga.springai.api.chat.embedding.EmbeddingsResponse;
import chat.giga.springai.api.chat.file.DeleteFileResponse;
import chat.giga.springai.api.chat.file.UploadFileResponse;
import chat.giga.springai.api.chat.file.UploadedFilesResponse;
import chat.giga.springai.api.chat.models.ModelsResponse;
import org.junit.jupiter.api.Test;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.core.io.support.SpringFactoriesLoader;

import static org.junit.jupiter.api.Assertions.assertNotNull;

class GigaChatRuntimeHintsTests {

    @Test
    void registersApiPayloadsThroughAotFactories() {
        var hints = new RuntimeHints();
        var loader = SpringFactoriesLoader.forResourceLocation("META-INF/spring/aot.factories");
        loader.load(RuntimeHintsRegistrar.class).stream()
                .filter(GigaChatRuntimeHints.class::isInstance)
                .findFirst()
                .orElseThrow()
                .registerHints(hints, getClass().getClassLoader());

        for (Class<?> type : new Class<?>[] {
                GigaChatOAuthClient.GigaChatAccessTokenResponse.class,
                CompletionRequest.class,
                CompletionResponse.class,
                EmbeddingsRequest.class,
                EmbeddingsResponse.class,
                DeleteFileResponse.class,
                UploadFileResponse.class,
                UploadedFilesResponse.class,
                ModelsResponse.class,
                CompletionResponse.Choice.class
        }) {
            assertNotNull(hints.reflection().getTypeHint(type), type.getName());
        }
    }
}
