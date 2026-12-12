package io.github.acwilan.laravel4j.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.scribejava.apis.GitHubApi;
import com.github.scribejava.core.builder.ServiceBuilder;
import com.github.scribejava.core.httpclient.jdk.JDKHttpClientConfig;
import com.github.scribejava.core.model.OAuthRequest;
import com.github.scribejava.core.model.Verb;
import com.github.scribejava.core.oauth.AccessTokenRequestParams;
import com.github.scribejava.core.oauth.OAuth20Service;
import com.github.scribejava.core.oauth2.clientauthentication.ClientAuthentication;
import com.github.scribejava.core.oauth2.clientauthentication.RequestBodyAuthenticationScheme;
import com.github.scribejava.core.pkce.PKCE;
import com.github.scribejava.core.pkce.PKCECodeChallengeMethod;

import java.io.IOException;
import java.security.NoSuchAlgorithmException;

/**
 * Adapts a GitHub OAuth App for {@link OAuthSignIn}. It uses the GitHub account's numeric
 * ID as the subject and uses the provider access token only to fetch that identity.
 */
public final class GitHubOAuthProvider implements OAuthSignIn.Provider {
    private final OAuth20Service service;

    /**
     * Configures the GitHub adapter to request {@code read:user} access.
     * @param clientId registered OAuth App client ID
     * @param clientSecret OAuth App secret supplied by the application
     * @param callbackUrl registered callback URL configured from a trusted public origin
     */
    public GitHubOAuthProvider(String clientId, String clientSecret, String callbackUrl) {
        service = new ServiceBuilder(clientId)
                .apiSecret(clientSecret)
                .callback(callbackUrl)
                .userAgent("Laravel4j")
                .httpClientConfig(JDKHttpClientConfig.defaultConfig()
                        .withConnectTimeout(5_000).withReadTimeout(10_000).withFollowRedirects(false))
                .defaultScope("read:user")
                .build(new GitHubApi() {
                    @Override
                    public ClientAuthentication getClientAuthentication() {
                        return RequestBodyAuthenticationScheme.instance();
                    }
                });
    }

    /** {@inheritDoc} */
    @Override
    public String authorizationUrl(String state, String verifier) throws NoSuchAlgorithmException {
        var pkce = new PKCE();
        pkce.setCodeVerifier(verifier);
        pkce.setCodeChallengeMethod(PKCECodeChallengeMethod.S256);
        pkce.setCodeChallenge(PKCECodeChallengeMethod.S256.transform2CodeChallenge(verifier));
        return service.createAuthorizationUrlBuilder().state(state).pkce(pkce).build();
    }

    /** {@inheritDoc} */
    @Override
    public String subject(String code, String verifier) throws Exception {
        var token = service.getAccessToken(AccessTokenRequestParams.create(code).pkceCodeVerifier(verifier));
        var request = new OAuthRequest(Verb.GET, "https://api.github.com/user");
        request.addHeader("Accept", "application/vnd.github+json");
        service.signRequest(token, request);
        try (var response = service.execute(request)) {
            if (response.isSuccessful()) {
                byte[] body = response.getStream().readNBytes(65_537);
                if (body.length > 65_536) {
                    throw new IOException("GitHub account response is too large");
                }
                JsonNode profile = Json.read(body, JsonNode.class);
                JsonNode id = profile == null ? null : profile.path("id");
                if (id != null && id.isIntegralNumber() && id.canConvertToLong() && id.longValue() > 0) {
                    return id.asText();
                }
            }
        }
        throw new IOException("GitHub account lookup failed");
    }
}
