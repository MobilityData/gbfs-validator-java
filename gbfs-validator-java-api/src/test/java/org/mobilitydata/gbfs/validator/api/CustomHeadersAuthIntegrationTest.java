package org.mobilitydata.gbfs.validator.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mobilitydata.gbfs.validator.api.handler.OpenApiGeneratorApplication;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Posts requests as raw JSON, the way API clients send them, to a feed server on localhost that
 * only answers requests carrying the expected API key header.
 */
@SpringBootTest(
  classes = OpenApiGeneratorApplication.class,
  properties = "loader.public-network-only=false"
)
@AutoConfigureMockMvc
public class CustomHeadersAuthIntegrationTest {

  private static final String API_KEY_HEADER = "X-Api-Key";
  private static final String API_KEY = "the-api-key";

  private static HttpServer feedServer;
  private static final List<String> receivedApiKeys =
    new CopyOnWriteArrayList<>();

  @Autowired
  private MockMvc mockMvc;

  @BeforeAll
  static void startFeedServer() throws IOException {
    feedServer =
      HttpServer.create(
        new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
        0
      );
    String baseUrl = "http://localhost:" + feedServer.getAddress().getPort();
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
      baseUrl
    );
    String systemInformation =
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
    feedServer.createContext("/gbfs.json", exchange -> serve(exchange, gbfs));
    feedServer.createContext(
      "/system_information.json",
      exchange -> serve(exchange, systemInformation)
    );
    feedServer.start();
  }

  private static void serve(HttpExchange exchange, String body)
    throws IOException {
    String apiKey = exchange.getRequestHeaders().getFirst(API_KEY_HEADER);
    receivedApiKeys.add(String.valueOf(apiKey));
    byte[] bytes = API_KEY.equals(apiKey)
      ? body.getBytes(StandardCharsets.UTF_8)
      : new byte[0];
    exchange.sendResponseHeaders(
      API_KEY.equals(apiKey) ? 200 : 401,
      bytes.length == 0 ? -1 : bytes.length
    );
    try (OutputStream out = exchange.getResponseBody()) {
      out.write(bytes);
    }
  }

  @AfterAll
  static void stopFeedServer() {
    feedServer.stop(0);
  }

  @BeforeEach
  void clearReceivedApiKeys() {
    receivedApiKeys.clear();
  }

  private String feedUrl() {
    return (
      "http://localhost:" + feedServer.getAddress().getPort() + "/gbfs.json"
    );
  }

  private String request(String headersJson) {
    return String.format(
      """
      {
        "feedUrl": "%s",
        "auth": { "authType": "customHeaders", "headers": %s }
      }
      """,
      feedUrl(),
      headersJson
    );
  }

  @Test
  void customHeadersAreSentToEveryFeedFile() throws Exception {
    // Rows with an empty key, as an unfilled form sends them, are skipped.
    String headers = String.format(
      """
      [
        { "key": "%s", "value": "%s" },
        { "key": "", "value": "" }
      ]
      """,
      API_KEY_HEADER,
      API_KEY
    );

    mockMvc
      .perform(
        post("/validate")
          .contentType(MediaType.APPLICATION_JSON)
          .content(request(headers))
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.summary.files", hasSize(2)))
      .andExpect(jsonPath("$.summary.files[0].systemErrors", empty()))
      .andExpect(jsonPath("$.summary.files[1].systemErrors", empty()));

    assertEquals(List.of(API_KEY, API_KEY), receivedApiKeys);
  }

  @Test
  void withoutTheHeaderTheFeedRefusesTheRequest() throws Exception {
    mockMvc
      .perform(
        post("/validate")
          .contentType(MediaType.APPLICATION_JSON)
          .content(
            request(
              String.format(
                "[{ \"key\": \"%s\", \"value\": \"wrong\" }]",
                API_KEY_HEADER
              )
            )
          )
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.summary.files", hasSize(1)))
      .andExpect(
        jsonPath("$.summary.files[0].systemErrors[0].error")
          .value("CONNECTION_ERROR")
      );

    assertEquals(List.of("wrong"), receivedApiKeys);
  }

  @Test
  void invalidHeaderIsABadRequest() throws Exception {
    mockMvc
      .perform(
        post("/validate")
          .contentType(MediaType.APPLICATION_JSON)
          .content(
            request("[{ \"key\": \"Host\", \"value\": \"example.com\" }]")
          )
      )
      .andExpect(status().isBadRequest())
      .andExpect(status().reason(containsString("Header not allowed: Host")));

    assertEquals(List.of(), receivedApiKeys);
  }
}
