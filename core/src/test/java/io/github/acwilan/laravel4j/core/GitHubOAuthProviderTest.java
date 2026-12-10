package io.github.acwilan.laravel4j.core;

import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;

final class GitHubOAuthProviderTest {
    @Test
    void sendsStateAndS256ChallengeToGitHub() throws Exception {
        // Given
        var provider = new GitHubOAuthProvider("fake-client", "fake-secret", "https://app.example.test/callback");
        String verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";

        // When
        var authorization = URI.create(provider.authorizationUrl("test-state", verifier));

        // Then
        assertThat(authorization.getScheme()).isEqualTo("https");
        assertThat(authorization.getHost()).isEqualTo("github.com");
        assertThat(authorization.getPath()).isEqualTo("/login/oauth/authorize");
        assertThat(authorization.getQuery()).contains("state=test-state", "client_id=fake-client",
                "redirect_uri=https://app.example.test/callback", "code_challenge_method=S256",
                "code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM");
        assertThat(authorization.getQuery()).doesNotContain(verifier, "fake-secret");
    }
}
