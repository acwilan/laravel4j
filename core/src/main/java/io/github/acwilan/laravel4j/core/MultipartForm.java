package io.github.acwilan.laravel4j.core;

import org.eclipse.jetty.http.HttpField;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.MultiPartFormData;
import org.eclipse.jetty.io.Content;
import org.eclipse.jetty.util.Promise;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Materialized multipart fields and uploads. The parser releases Jetty's parts after copying their contents.
 *
 * @param fields text field values in occurrence order
 * @param files file parts in occurrence order
 */
record MultipartForm(Map<String, List<String>> fields, Map<String, List<UploadedFile>> files) {
    static final int MAX_BODY_BYTES = 4 * 1024 * 1024;
    private static final int MAX_FILE_BYTES = 2 * 1024 * 1024;
    private static final int MAX_PARTS = 128;
    private static final int MAX_PART_HEADER_BYTES = 8 * 1024;

    static MultipartForm parse(String contentType, byte[] body) throws IOException {
        var parser = new MultiPartFormData.Parser(boundary(contentType));
        parser.setMaxMemoryFileSize(MAX_BODY_BYTES);
        parser.setMaxParts(MAX_PARTS);
        parser.setPartHeadersMaxLength(MAX_PART_HEADER_BYTES);
        Map<String, List<String>> fields = new LinkedHashMap<>();
        Map<String, List<UploadedFile>> files = new LinkedHashMap<>();
        var parsed = new CompletableFuture<MultiPartFormData.Parts>();
        parser.parse(Content.Source.from(ByteBuffer.wrap(body)), Promise.Invocable.toPromise(parsed));
        try (var parts = parsed.join()) {
            for (var part : parts) {
                String name = part.getName();
                if (name == null || name.isEmpty()
                        || !isFormData(part.getHeaders().get(HttpHeader.CONTENT_DISPOSITION))) {
                    throw new HttpException(400, "Expected a named form-data part");
                }
                if (part.getFileName() == null) {
                    String value = UTF_8.newDecoder().decode(Content.Source.asByteBuffer(part.getContentSource())).toString();
                    Request.addValue(fields, name, value);
                } else {
                    if (part.getLength() > MAX_FILE_BYTES) {
                        throw new HttpException(413, "Uploaded file is too large");
                    }
                    var content = new CompletableFuture<byte[]>();
                    Content.Source.asByteArrayAsync(part.getContentSource(), MAX_FILE_BYTES,
                            Promise.Invocable.toPromise(content));
                    byte[] bytes = content.join();
                    var file = new UploadedFile(part.getFileName(), part.getHeaders().get(HttpHeader.CONTENT_TYPE), bytes);
                    Request.addValue(files, name, file);
                }
            }
        } catch (CompletionException exception) {
            if (exception.getCause() instanceof IllegalStateException) {
                throw new HttpException(413, "Multipart part limit exceeded");
            }
            throw new HttpException(400, "Malformed multipart request body");
        }
        return new MultipartForm(Request.freezeValues(fields), Request.freezeValues(files));
    }

    private static String boundary(String contentType) {
        Map<String, String> parameters = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try {
            HttpField.getValueParameters(contentType, parameters);
        } catch (IllegalArgumentException exception) {
            throw new HttpException(400, "Malformed multipart content type");
        }
        String boundary = parameters.get("boundary");
        if (boundary == null || boundary.isBlank() || boundary.length() > 70) {
            throw new HttpException(400, "Invalid multipart boundary");
        }
        return boundary;
    }

    private static boolean isFormData(String disposition) {
        return disposition != null && disposition.split(";", 2)[0].trim().equalsIgnoreCase("form-data");
    }
}
