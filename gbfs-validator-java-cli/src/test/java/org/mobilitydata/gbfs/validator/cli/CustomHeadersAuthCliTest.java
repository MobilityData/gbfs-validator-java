package org.mobilitydata.gbfs.validator.cli;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.junit.jupiter.api.Assertions.*;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class CustomHeadersAuthCliTest {

  private static final String SYSTEM_INFORMATION =
    """
    {
      "last_updated": 1609459200,
      "ttl": 0,
      "version": "2.2",
      "data": {
        "system_id": "test_system",
        "language": "en",
        "name": "Test Bike Share",
        "timezone": "America/New_York"
      }
    }
    """;

  private WireMockServer wireMockServer;

  @BeforeEach
  void setUp() {
    wireMockServer = new WireMockServer(wireMockConfig().dynamicPort());
    wireMockServer.start();
    WireMock.configureFor("localhost", wireMockServer.port());

    String gbfs = String.format(
      """
      {
        "last_updated": 1609459200,
        "ttl": 0,
        "version": "2.2",
        "data": {
          "en": {
            "feeds": [
              { "name": "system_information", "url": "%s/system_information.json" }
            ]
          }
        }
      }
      """,
      baseUrl()
    );
    stubFor(get(anyUrl()).willReturn(aResponse().withStatus(401)));
    stubFor(
      get("/gbfs.json")
        .withHeader("X-Api-Key", equalTo("the-key"))
        .withHeader("X-Client", equalTo("cli test"))
        .willReturn(aResponse().withBody(gbfs))
    );
    stubFor(
      get("/system_information.json")
        .withHeader("X-Api-Key", equalTo("the-key"))
        .withHeader("X-Client", equalTo("cli test"))
        .willReturn(aResponse().withBody(SYSTEM_INFORMATION))
    );
  }

  @AfterEach
  void tearDown() {
    wireMockServer.stop();
  }

  private String baseUrl() {
    return "http://localhost:" + wireMockServer.port();
  }

  @Test
  void headersAreSentToEveryFeedFile() {
    GbfsValidatorCliIntegrationTest.CliResult result =
      GbfsValidatorCliIntegrationTest.execute(
        "-u",
        baseUrl() + "/gbfs.json",
        "--auth-type",
        "HEADERS",
        "-H",
        "X-Api-Key: the-key",
        "--header",
        "X-Client:cli test"
      );

    // 1 is a validation error in the minimal feed; a load failure would be 2.
    assertTrue(result.exitCode == 0 || result.exitCode == 1, result.output);
    assertTrue(result.output.contains("✓ system_information"), result.output);
    for (String path : List.of("/gbfs.json", "/system_information.json")) {
      verify(
        getRequestedFor(urlEqualTo(path))
          .withHeader("X-Api-Key", equalTo("the-key"))
          .withHeader("X-Client", equalTo("cli test"))
      );
    }
  }

  @Test
  void headersAuthWithoutHeaderFails() {
    GbfsValidatorCliIntegrationTest.CliResult result =
      GbfsValidatorCliIntegrationTest.execute(
        "-u",
        baseUrl() + "/gbfs.json",
        "--auth-type",
        "HEADERS"
      );

    assertEquals(2, result.exitCode, result.output);
    assertTrue(result.output.contains("no --header provided"), result.output);
    verify(0, getRequestedFor(anyUrl()));
  }

  @Test
  void parseHeadersSplitsOnTheFirstColon() {
    assertEquals(
      Map.of("X-Api-Key", "the-key", "X-Url", "https://example.com"),
      AuthenticationHandler.parseHeaders(
        List.of("X-Api-Key: the-key", " X-Url :https://example.com ")
      )
    );
  }

  @Test
  void parseHeadersRejectsHeadersWithoutName() {
    for (String header : List.of("X-Api-Key=secret", ": value")) {
      IllegalArgumentException e = assertThrows(
        IllegalArgumentException.class,
        () -> AuthenticationHandler.parseHeaders(List.of(header)),
        header
      );
      assertFalse(e.getMessage().contains("secret"), e.getMessage());
    }
  }
}
