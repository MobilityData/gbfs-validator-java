package org.mobilitydata.gbfs.validator.loader;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.junit.jupiter.api.Assertions.*;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mobilitydata.gbfs.validator.loader.auth.BearerTokenAuth;
import org.mobilitydata.gbfs.validator.loader.auth.CustomHeadersAuth;
import org.mobilitydata.gbfs.validator.loader.auth.OAuthClientCredentialsGrantAuth;

/**
 * Credentials and custom headers are only sent to the requested origin. localhost and 127.0.0.1
 * reach the same WireMock server but are different origins, so a redirect between them is a
 * cross-origin redirect.
 */
public class RedirectCredentialsTest {

  private static final String DISCOVERY =
    "{\"version\": \"3.0\", \"data\": {\"feeds\": []}}";

  private WireMockServer wireMockServer;

  @BeforeEach
  void setUp() {
    wireMockServer = new WireMockServer(wireMockConfig().dynamicPort());
    wireMockServer.start();
    WireMock.configureFor("localhost", wireMockServer.port());
    stubFor(get("/final.json").willReturn(aResponse().withBody(DISCOVERY)));
  }

  @AfterEach
  void tearDown() {
    wireMockServer.stop();
  }

  private String url(String host, String path) {
    return "http://" + host + ":" + wireMockServer.port() + path;
  }

  private void redirectTo(String location) {
    stubFor(
      get("/gbfs.json")
        .willReturn(
          aResponse().withStatus(302).withHeader("Location", location)
        )
    );
  }

  private static Loader loaderWithHeaders(Map<String, String> headers) {
    return new Loader(50, 20, 5, 5, 4, headers);
  }

  private void assertRedirectBlocked(List<LoadedFile> files) {
    assertEquals(1, files.size());
    assertNull(files.get(0).fileContents());
    LoaderError error = files.get(0).loaderErrors().get(0);
    assertEquals("REDIRECT_BLOCKED", error.error());
    assertTrue(error.message().contains("http://127.0.0.1:"), error.message());
    assertFalse(error.message().contains("/final.json"), error.message());
    verify(0, getRequestedFor(urlEqualTo("/final.json")));
  }

  @Test
  void customHeaderIsNotSentToAnotherOrigin() throws IOException {
    redirectTo(url("127.0.0.1", "/final.json"));
    Loader loader = loaderWithHeaders(Map.of("X-Api-Key", "key"));
    try {
      assertRedirectBlocked(loader.load(url("localhost", "/gbfs.json")));
    } finally {
      loader.close();
    }
  }

  @Test
  void authorizationIsNotSentToAnotherOrigin() throws IOException {
    redirectTo(url("127.0.0.1", "/final.json"));
    Loader loader = new Loader();
    try {
      assertRedirectBlocked(
        loader.load(
          url("localhost", "/gbfs.json"),
          new BearerTokenAuth("token")
        )
      );
    } finally {
      loader.close();
    }
  }

  @Test
  void customHeadersAuthIsNotSentToAnotherOrigin() throws IOException {
    redirectTo(url("127.0.0.1", "/final.json"));
    Loader loader = new Loader();
    try {
      assertRedirectBlocked(
        loader.load(
          url("localhost", "/gbfs.json"),
          new CustomHeadersAuth(Map.of("X-Api-Key", "key"))
        )
      );
    } finally {
      loader.close();
    }
  }

  @Test
  void redirectWithinTheOriginKeepsCustomHeadersAuth() throws IOException {
    redirectTo("/final.json");
    Loader loader = new Loader();
    try {
      List<LoadedFile> files = loader.load(
        url("localhost", "/gbfs.json"),
        new CustomHeadersAuth(Map.of("X-Api-Key", "key"))
      );
      assertTrue(files.get(0).loaderErrors().isEmpty());
      verify(
        getRequestedFor(urlEqualTo("/final.json"))
          .withHeader("X-Api-Key", equalTo("key"))
      );
    } finally {
      loader.close();
    }
  }

  @Test
  void redirectToAnotherOriginIsFollowedWithoutCredentials()
    throws IOException {
    redirectTo(url("127.0.0.1", "/final.json"));
    Loader loader = new Loader();
    try {
      List<LoadedFile> files = loader.load(url("localhost", "/gbfs.json"));
      assertTrue(files.get(0).loaderErrors().isEmpty());
      assertNotNull(files.get(0).fileContents());
    } finally {
      loader.close();
    }
  }

  @Test
  void redirectWithinTheOriginKeepsCustomHeaders() throws IOException {
    redirectTo("/final.json");
    Loader loader = loaderWithHeaders(Map.of("X-Api-Key", "key"));
    try {
      List<LoadedFile> files = loader.load(url("localhost", "/gbfs.json"));
      assertTrue(files.get(0).loaderErrors().isEmpty());
      verify(
        getRequestedFor(urlEqualTo("/final.json"))
          .withHeader("X-Api-Key", equalTo("key"))
      );
    } finally {
      loader.close();
    }
  }

  @Test
  void tokenRequestDoesNotFollowRedirects() throws IOException {
    stubFor(
      post("/token")
        .willReturn(
          aResponse().withStatus(307).withHeader("Location", "/other-token")
        )
    );
    Loader loader = new Loader();
    try {
      List<LoadedFile> files = loader.load(
        url("localhost", "/gbfs.json"),
        new OAuthClientCredentialsGrantAuth(
          "client",
          "secret",
          url("localhost", "/token")
        )
      );
      LoaderError error = files.get(0).loaderErrors().get(0);
      assertEquals("CONNECTION_ERROR", error.error());
      assertTrue(error.message().contains("307"), error.message());
      verify(0, postRequestedFor(urlEqualTo("/other-token")));
      verify(0, getRequestedFor(urlEqualTo("/gbfs.json")));
    } finally {
      loader.close();
    }
  }
}
