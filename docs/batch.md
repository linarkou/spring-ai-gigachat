# Пакетная обработка запросов

`GigaChatBatchClient` отправляет пакет запросов одним вызовом. GigaChat выполняет его асинхронно.
Метод `create` возвращает сведения о задаче. Приложение само выбирает, когда проверить статус и скачать результат.

Со стартером внедрите `GigaChatBatchClient` через конструктор. Отдельная автоконфигурация использует
[настройки авторизации](../README.md#способы-авторизации), базовый URL и таймауты GigaChat.
Если вы объявите собственный бин этого типа, стартер использует его. Без Spring Boot передайте в
`new GigaChatBatchClient(restClient)` клиент с настроенными базовым URL и авторизацией.

## Отправка пакета

В одном пакете можно передать несколько запросов одного типа. Для каждой строки клиент создаёт
строковый идентификатор по порядку аргументов, начиная с `"1"`. Сохраните соответствие идентификаторов
исходным данным и сопоставляйте результаты по `id`.

```java
import chat.giga.springai.api.chat.GigaChatBatchClient;
import chat.giga.springai.api.chat.completion.CompletionRequest;
import chat.giga.springai.api.chat.embedding.EmbeddingsRequest;
import java.util.List;
import tools.jackson.databind.JsonNode;

class BatchExample {
    private final GigaChatBatchClient batches;

    BatchExample(GigaChatBatchClient batches) {
        this.batches = batches;
    }

    String submitChat() {
        var message = new CompletionRequest.Message(CompletionRequest.Role.user, "Что такое RAG?");
        var request = CompletionRequest.builder()
                .model("GigaChat")
                .messages(List.of(message))
                .build();
        return batches.create(request).id();
    }

    String submitEmbeddings() {
        var first = new EmbeddingsRequest("Embeddings", List.of("Москва"));
        var second = new EmbeddingsRequest("Embeddings", List.of("Казань"));
        return batches.create(first, second).id();
    }

    record Line(String id, JsonNode result, JsonNode error) {}

    void readIfReady(String jobId) {
        batches.get(jobId)
                .map(GigaChatBatchClient.Batch::outputFileId)
                .ifPresent(fileId -> batches.forEachResult(fileId, Line.class, line -> {
                    if (line.error() != null && !line.error().isNull()) {
                        System.err.println("Ошибка запроса " + line.id() + ": " + line.error());
                    } else {
                        System.out.println("Ответ " + line.id() + ": " + line.result());
                    }
                }));
    }
}
```

Для собственных идентификаторов подготовьте JSONL в UTF-8 и вызовите
`batches.create(GigaChatBatchClient.Method.EMBEDDINGS, jsonlBytes)`.
Каждая строка должна содержать уникальный в пределах файла `id` и тело запроса в `request`.

```json
{"id":"city-77","request":{"model":"Embeddings","input":["Москва"]}}
```

## Чтение больших ответов

- `get(jobId)` возвращает `Optional.empty()`, если в ответе нет такой задачи. Ошибки HTTP пробрасываются вызывающему коду.
- `forEachBatch(consumer)` обрабатывает задачи по одной. Метод `list()` собирает их в список в памяти.
- `forEachResult(outputFileId, Line.class, consumer)` читает файл результатов по одной записи.
  Тип `Line` описывает всю строку JSONL вместе с `id`, `result` и `error`. Можно передать и `JsonNode.class`.
  Обработчик вызывается синхронно. Если он выбросит исключение, чтение остановится, соединение освободится.
  Чтобы ограничить расход памяти, обрабатывайте записи сразу и избегайте перехватчиков, буферизующих тело ответа.

[Пакетный режим GigaChat и ограничения](https://developers.sber.ru/docs/ru/gigachat/guides/batches)
