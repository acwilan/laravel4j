package io.github.acwilan.laravel4j.core;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

final class RequestTest {
    private static final String FORM = "application/x-www-form-urlencoded";
    private static final String MULTIPART = "multipart/form-data; Boundary=\"test-boundary\"";

    @Test
    void readsRepeatedQueryParametersSeparatelyFromTheBody() throws Exception {
        // Given
        var router = new Router();
        router.post("/", request -> Response.json(200, request.query()));

        // When
        var response = post(router, "/?tag=one&tag=caf%C3%A9+au+lait&empty=", FORM, "tag=body", false);

        // Then
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response)).isEqualTo(Json.read("""
                {"tag":["one","café au lait"],"empty":[""]}
                """.getBytes(UTF_8), JsonNode.class));
    }

    @Test
    void readsAndCachesUrlEncodedFormFields() throws Exception {
        // Given
        var router = new Router();
        router.patch("/", request -> Response.json(200, Map.of("first", request.form(), "again", request.form())));

        // When
        var response = send(router, "/", "PATCH", FORM + "; charset=UTF-8",
                HttpRequest.BodyPublishers.ofString("label=caf%C3%A9&label=a%2Bb&flag&formula=a=b"));

        // Then
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("first")).isEqualTo(Json.read("""
                {"label":["café","a+b"],"flag":[""],"formula":["a=b"]}
                """.getBytes(UTF_8), JsonNode.class));
        assertThat(json(response).get("again")).isEqualTo(json(response).get("first"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"label=%", "label=%2", "label=%XY", "label=%C3%28", "label=%FF"})
    void rejectsMalformedUrlEncodedForms(String body) throws Exception {
        // Given
        var router = formRoutes();

        // When
        var response = post(router, "/", FORM, body, false);

        // Then
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).isEqualTo("Malformed form request body");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void boundsFormBodiesWithOrWithoutContentLength(boolean chunked) throws Exception {
        // Given
        var router = formRoutes();
        String body = "label=" + "a".repeat(1024 * 1024);

        // When
        var response = post(router, "/", FORM, body, chunked);

        // Then
        assertThat(response.statusCode()).isEqualTo(413);
    }

    @Test
    void boundsRepeatedFormValues() throws Exception {
        // Given
        var router = formRoutes();
        String body = "label=a&".repeat(1_000) + "label=b";

        // When
        var response = post(router, "/", FORM, body, false);

        // Then
        assertThat(response.statusCode()).isEqualTo(413);
    }

    @Test
    void readsRepeatedMultipartFieldsAndFiles() throws Exception {
        // Given
        var router = new Router();
        router.post("/", request -> {
            var files = request.files().get("attachment");
            var first = files.getFirst();
            return Response.json(200, Map.of(
                    "fields", request.form(), "name", first.filename(), "size", first.size(),
                    "type", first.contentType().orElseThrow(), "bytes", first.bytes(),
                    "second", files.getLast().filename()));
        });
        String body = fieldPart("café") + fieldPart("") + filePart("one.bin", "\u0000\u0001a")
                + filePart("two.bin", "b") + endMultipart();

        // When
        var response = post(router, "/", MULTIPART, body, false);

        // Then
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response)).isEqualTo(Json.read("""
                {"fields":{"label":["café",""]},"name":"one.bin","size":3,
                 "type":"application/octet-stream","bytes":"AAFh","second":"two.bin"}
                """.getBytes(UTF_8), JsonNode.class));
    }

    @ParameterizedTest
    @CsvSource(value = {
            "multipart/form-data|nothing",
            "multipart/form-data; boundary=\"test-boundary|nothing",
            "multipart/form-data; boundary=test-boundary|--test-boundary",
            "multipart/form-data; boundary=test-boundary|--test-boundary\\r\\nContent-Disposition: form-data\\r\\n\\r\\nx\\r\\n--test-boundary--\\r\\n"
    }, delimiter = '|')
    void rejectsMalformedMultipartForms(String contentType, String body) throws Exception {
        // Given
        var router = formRoutes();

        // When
        var response = post(router, "/", contentType, body.replace("\\r", "\r").replace("\\n", "\n"), false);

        // Then
        assertThat(response.statusCode()).isEqualTo(400);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void boundsIndividualUploads(boolean chunked) throws Exception {
        // Given
        var router = formRoutes();
        String body = filePart("large.bin", "a".repeat(2 * 1024 * 1024 + 1)) + endMultipart();

        // When
        var response = post(router, "/", MULTIPART, body, chunked);

        // Then
        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(response.body()).isEqualTo("Uploaded file is too large");
    }

    @Test
    void boundsCombinedUploadsEvenWithoutContentLength() throws Exception {
        // Given
        var router = formRoutes();
        String content = "a".repeat(2 * 1024 * 1024);
        String body = filePart("first.bin", content) + filePart("second.bin", content) + endMultipart();

        // When
        var response = post(router, "/", MULTIPART, body, true);

        // Then
        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(response.body()).isEqualTo("Request body is too large");
    }

    @Test
    void boundsMultipartPartCount() throws Exception {
        // Given
        var router = formRoutes();
        String body = fieldPart("x").repeat(129) + endMultipart();

        // When
        var response = post(router, "/", MULTIPART, body, false);

        // Then
        assertThat(response.statusCode()).isEqualTo(413);
    }

    @Test
    void returnsAllBeanValidationMessagesByFieldInJson() throws Exception {
        // Given
        try (var validation = new Validation()) {
            var router = validationRoutes(validation);

            // When
            var response = post(router, "/", "application/json", "{\"title\":\"\"}", false);

            // Then
            assertThat(response.statusCode()).isEqualTo(422);
            assertThat(response.headers().firstValue("Content-Type")).contains("application/json");
            assertThat(json(response)).isEqualTo(Json.read("""
                    {"message":"The given data was invalid.","errors":{
                      "title":["Enter a title.","Use a longer title."],"completed":["Choose a status."]}}
                    """.getBytes(UTF_8), JsonNode.class));
        }
    }

    @Test
    void passesValidInputThroughToTheHandler() throws Exception {
        // Given
        try (var validation = new Validation()) {
            var router = validationRoutes(validation);

            // When
            var response = post(router, "/", "application/json", "{\"title\":\"OK\",\"completed\":false}", false);

            // Then
            assertThat(response.statusCode()).isEqualTo(201);
            assertThat(json(response).path("title").asText()).isEqualTo("OK");
        }
    }

    private static Router formRoutes() {
        var router = new Router();
        router.post("/", request -> Response.json(200, request.form()));
        return router;
    }

    private static Router validationRoutes(Validation validation) {
        var router = new Router();
        router.post("/", request -> Response.json(201, validation.validate(request.json(Input.class))));
        return router;
    }

    private static String fieldPart(String value) {
        return "--test-boundary\r\nContent-Disposition: form-data; name=\"label\"\r\n\r\n" + value + "\r\n";
    }

    private static String filePart(String name, String value) {
        return "--test-boundary\r\nContent-Disposition: form-data; name=\"attachment\"; filename=\"" + name
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n" + value + "\r\n";
    }

    private static String endMultipart() {
        return "--test-boundary--\r\n";
    }

    private static HttpResponse<String> post(Router router, String path, String type, String body, boolean chunked)
            throws Exception {
        var publisher = chunked
                ? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body.getBytes(UTF_8)))
                : HttpRequest.BodyPublishers.ofString(body);
        return send(router, path, "POST", type, publisher);
    }

    private static HttpResponse<String> send(
            Router router, String path, String method, String type, HttpRequest.BodyPublisher body) throws Exception {
        try (var app = Application.start("127.0.0.1", 0, router);
             var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + path))
                    .header("Content-Type", type).method(method, body).build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private static JsonNode json(HttpResponse<String> response) throws Exception {
        return Json.read(response.body().getBytes(UTF_8), JsonNode.class);
    }

    record Input(@NotBlank(message = "Enter a title.") @Size(min = 2, message = "Use a longer title.") String title,
                 @NotNull(message = "Choose a status.") Boolean completed) {}
}
