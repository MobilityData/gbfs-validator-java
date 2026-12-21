package org.mobilitydata.gbfs.validator.cli;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.mobilitydata.gbfs.validator.loader.auth.Authentication;
import org.mobilitydata.gbfs.validator.loader.auth.BasicAuth;
import org.mobilitydata.gbfs.validator.loader.auth.BearerTokenAuth;
import org.mobilitydata.gbfs.validator.loader.auth.CustomHeadersAuth;
import org.mobilitydata.gbfs.validator.loader.auth.OAuthClientCredentialsGrantAuth;

public class AuthenticationHandler {

  public static Authentication buildAuthentication(AuthOptions authOptions) {
    if (authOptions == null || authOptions.authType == null) {
      return null;
    }

    return switch (authOptions.authType) {
      case BASIC -> {
        if (authOptions.basicAuth == null) {
          throw new IllegalArgumentException(
            "Basic auth selected but --username and --password not provided"
          );
        }
        yield new BasicAuth(
          authOptions.basicAuth.username,
          authOptions.basicAuth.password
        );
      }
      case BEARER -> {
        if (authOptions.bearerAuth == null) {
          throw new IllegalArgumentException(
            "Bearer auth selected but --token not provided"
          );
        }
        yield new BearerTokenAuth(authOptions.bearerAuth.token);
      }
      case OAUTH -> {
        if (authOptions.oauthOptions == null) {
          throw new IllegalArgumentException(
            "OAuth auth selected but credentials not provided"
          );
        }
        yield new OAuthClientCredentialsGrantAuth(
          authOptions.oauthOptions.clientId,
          authOptions.oauthOptions.clientSecret,
          authOptions.oauthOptions.tokenUrl
        );
      }
      case HEADERS -> {
        if (authOptions.headerOptions == null) {
          throw new IllegalArgumentException(
            "Headers auth selected but no --header provided"
          );
        }
        yield new CustomHeadersAuth(
          parseHeaders(authOptions.headerOptions.headers)
        );
      }
    };
  }

  /**
   * Parses headers given as "Name: value", like curl's -H option. Surrounding whitespace is
   * removed from the name and the value.
   */
  static Map<String, String> parseHeaders(List<String> headers) {
    Map<String, String> parsed = new LinkedHashMap<>();
    for (String header : headers) {
      int colon = header.indexOf(':');
      if (colon <= 0) {
        // The header is not echoed: without a colon its value cannot be told apart from its name.
        throw new IllegalArgumentException(
          "Invalid --header, expected \"Name: value\""
        );
      }
      parsed.put(
        header.substring(0, colon).strip(),
        header.substring(colon + 1).strip()
      );
    }
    return parsed;
  }
}
