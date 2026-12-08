package io.github.acwilan.laravel4j.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

final class JsonResourceTest {
    private static final Account ACCOUNT = new Account(7, "Ada", "private@example.com");
    private static final JsonResource<Account, AccountDto> RESOURCE =
            account -> new AccountDto(account.id(), account.name());

    @Test
    void exposesOnlyDtoFieldsInSingleResource() {
        // Given
        var account = ACCOUNT;

        // When
        var response = RESOURCE.response(201, account);

        // Then
        assertThat(response.status()).isEqualTo(201);
        assertThat(response.headers()).containsEntry("Content-Type", "application/json");
        assertThat(new String(response.body(), UTF_8)).isEqualTo("""
                {"data":{"id":7,"name":"Ada"}}""");
    }

    @Test
    void preservesInputOrderInCollection() {
        // Given
        var accounts = List.of(ACCOUNT, new Account(2, "Sam", "another@example.com"));

        // When
        var response = RESOURCE.collection(200, accounts);

        // Then
        assertThat(new String(response.body(), UTF_8)).isEqualTo("""
                {"data":[{"id":7,"name":"Ada"},{"id":2,"name":"Sam"}]}""");
    }

    @Test
    void includesPaginationMetadataAlongsideMappedDtos() {
        // Given
        var accounts = List.of(ACCOUNT);

        // When
        var response = RESOURCE.page(200, accounts, 2, 1, true);

        // Then
        assertThat(new String(response.body(), UTF_8)).isEqualTo("""
                {"data":[{"id":7,"name":"Ada"}],"meta":{"page":2,"perPage":1,"hasNext":true}}""");
    }

    @Test
    void keepsPaginationMetadataForAnEmptyPage() {
        // Given
        List<Account> accounts = List.of();

        // When
        var response = RESOURCE.page(200, accounts, 4, 20, false);

        // Then
        assertThat(new String(response.body(), UTF_8)).isEqualTo("""
                {"data":[],"meta":{"page":4,"perPage":20,"hasNext":false}}""");
    }

    @ParameterizedTest
    @CsvSource({"0,20", "1,0", "-1,20", "1,-20"})
    void rejectsNonPositivePagination(int page, int perPage) {
        // Given
        List<Account> accounts = List.of();

        // When / Then
        assertThatIllegalArgumentException().isThrownBy(() -> RESOURCE.page(200, accounts, page, perPage, false));
    }

    @Test
    void serializesObjectsDirectlyThroughResponseJson() {
        // Given
        var account = ACCOUNT;

        // When
        var response = Response.json(200, account);

        // Then
        assertThat(new String(response.body(), UTF_8)).isEqualTo("""
                {"id":7,"name":"Ada","email":"private@example.com"}""");
    }

    private record Account(long id, String name, String email) {}

    private record AccountDto(long id, String name) {}
}
