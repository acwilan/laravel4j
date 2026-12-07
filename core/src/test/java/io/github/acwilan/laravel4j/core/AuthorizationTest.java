package io.github.acwilan.laravel4j.core;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

final class AuthorizationTest {
    private enum Ability { VIEW, UPDATE }

    private record Document(long owner) {}
    private record OtherResource(long owner) {}

    @Test
    void evaluatesTheRegisteredPolicyForTheRequestedAbility() {
        // Given
        var authorization = new Authorization<Long, Ability>();
        authorization.register(Document.class, (user, ability, document) ->
                user == document.owner() && ability == Ability.VIEW);

        // When
        boolean allowed = authorization.allows(Optional.of(1L), Ability.VIEW, new Document(1L));

        // Then
        assertThat(allowed).isTrue();
    }

    @Test
    void deniesAnAbilityThatThePolicyDoesNotGrant() {
        // Given
        var authorization = new Authorization<Long, Ability>();
        authorization.register(Document.class, (user, ability, document) -> ability == Ability.VIEW);

        // When
        boolean allowed = authorization.allows(Optional.of(1L), Ability.UPDATE, new Document(1L));

        // Then
        assertThat(allowed).isFalse();
    }

    @Test
    void deniesGuestsEvenWhenThePolicyWouldAllowAccess() {
        // Given
        var authorization = new Authorization<Long, Ability>();
        authorization.register(Document.class, (user, ability, document) -> true);

        // When
        boolean allowed = authorization.allows(Optional.empty(), Ability.VIEW, new Document(1L));

        // Then
        assertThat(allowed).isFalse();
    }

    @Test
    void deniesResourcesWithoutARegisteredPolicy() {
        // Given
        var authorization = new Authorization<Long, Ability>();
        authorization.register(Document.class, (user, ability, document) -> true);

        // When
        boolean allowed = authorization.allows(Optional.of(1L), Ability.VIEW, new OtherResource(1L));

        // Then
        assertThat(allowed).isFalse();
    }

    @Test
    void rejectsDuplicateRegistration() {
        // Given
        var authorization = new Authorization<Long, Ability>();
        authorization.register(Document.class, (user, ability, document) -> false);

        // When / Then
        assertThatIllegalStateException().isThrownBy(() ->
                authorization.register(Document.class, (user, ability, document) -> true));
    }
}
