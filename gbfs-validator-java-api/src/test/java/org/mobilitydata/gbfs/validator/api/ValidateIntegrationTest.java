package org.mobilitydata.gbfs.validator.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mobilitydata.gbfs.validator.api.handler.OpenApiGeneratorApplication;
import org.mobilitydata.gbfs.validator.api.model.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

// The test feeds are local files, which the API refuses by default (loader.public-network-only).
@SpringBootTest(
  classes = OpenApiGeneratorApplication.class,
  properties = "loader.public-network-only=false"
)
@AutoConfigureMockMvc
public class ValidateIntegrationTest {

  @Autowired
  private MockMvc mockMvc;

  @Autowired
  private ObjectMapper objectMapper;

  private static Path testFeedDir;

  @BeforeAll
  static void setup(@TempDir Path tempDir) throws Exception {
    // Create test feed files with correct file:// URLs
    testFeedDir = tempDir.resolve("test-feeds");
    Files.createDirectories(testFeedDir);

    // Create system_information.json
    String systemInfo =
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
    Files.writeString(
      testFeedDir.resolve("system_information.json"),
      systemInfo
    );

    // Create gbfs.json with file:// URL pointing to system_information.json
    String gbfsJson = String.format(
      """
      {
        "last_updated": 1609459200,
        "ttl": 0,
        "version": "2.2",
        "data": {
          "en": {
            "feeds": [
              {
                "name": "system_information",
                "url": "file://%s"
              }
            ]
          }
        }
      }
      """,
      testFeedDir.resolve("system_information.json").toAbsolutePath()
    );
    Files.writeString(testFeedDir.resolve("gbfs.json"), gbfsJson);

    // A pre-v3 discovery file that lists itself under each language
    Path multiLanguageGbfs = testFeedDir.resolve("multi-language-gbfs.json");
    Files.writeString(
      multiLanguageGbfs,
      String.format(
        """
        {
          "last_updated": 1609459200,
          "ttl": 0,
          "version": "2.2",
          "data": {
            "en": {
              "feeds": [
                { "name": "gbfs", "url": "file://%1$s" },
                { "name": "system_information", "url": "file://%2$s" }
              ]
            },
            "fr": {
              "feeds": [
                { "name": "gbfs", "url": "file://%1$s" },
                { "name": "system_information", "url": "file://%2$s" }
              ]
            }
          }
        }
        """,
        multiLanguageGbfs.toAbsolutePath(),
        testFeedDir.resolve("system_information.json").toAbsolutePath()
      )
    );
  }

  @Test
  void testValidate_GbfsListedUnderEachLanguage_KeepsItsLanguage()
    throws Exception {
    ValidatePostRequest request = new ValidatePostRequest();
    request.setFeedUrl(
      "file://" +
      testFeedDir.resolve("multi-language-gbfs.json").toAbsolutePath()
    );

    mockMvc
      .perform(
        post("/validate")
          .contentType(MediaType.APPLICATION_JSON)
          .content(objectMapper.writeValueAsString(request))
      )
      .andExpect(status().isOk())
      .andExpect(
        jsonPath("$.summary.files[?(@.name == 'gbfs' && @.language == 'en')]")
          .exists()
      )
      .andExpect(
        jsonPath("$.summary.files[?(@.name == 'gbfs' && @.language == 'fr')]")
          .exists()
      )
      .andExpect(
        jsonPath(
          "$.summary.files[?(@.name == 'system_information' && @.language == 'fr')]"
        )
          .exists()
      );
  }

  @Test
  void testValidate_AggregateFeed_UsesEachSystemsRegions(@TempDir Path dir)
    throws Exception {
    Path north = Files.createDirectory(dir.resolve("north"));
    Path south = Files.createDirectory(dir.resolve("south"));
    String system =
      """
      {"system_id":"%s","language":"en","name":"Test Bikes","timezone":"Europe/Oslo"}
      """;
    String regions =
      """
      {"regions":[{"region_id":"%s","name":"Test Region"}]}
      """;
    // Both stations reference the southern region. Only one belongs to it.
    String stations =
      """
      {"stations":[{"station_id":"1","name":"Park","lat":60,"lon":10,"region_id":"south"}]}
      """;

    String stationStatus =
      """
      {"stations":[{"station_id":"1","is_installed":true,"is_renting":true,
      "is_returning":true,"last_reported":1609459200,"num_bikes_available":2}]}
      """;

    // Deliberately list the regions in the opposite order to the stations.
    List<Map<String, String>> feeds = List.of(
      writeFeed(north, "system_information", system.formatted("north")),
      writeFeed(south, "system_information", system.formatted("south")),
      writeFeed(south, "system_regions", regions.formatted("south")),
      writeFeed(north, "system_regions", regions.formatted("north")),
      writeFeed(north, "station_information", stations),
      writeFeed(south, "station_information", stations),
      writeFeed(north, "station_status", stationStatus),
      writeFeed(south, "station_status", stationStatus),
      writeFeed(
        dir,
        "gbfs_versions",
        """
        {"versions":[{"version":"2.3","url":"https://example.org/gbfs.json"}]}
        """
      )
    );

    Map<String, String> discovery = writeFeed(
      dir,
      "gbfs",
      objectMapper.writeValueAsString(Map.of("en", Map.of("feeds", feeds)))
    );
    ValidatePostRequest request = new ValidatePostRequest();
    request.setFeedUrl(discovery.get("url"));

    mockMvc
      .perform(
        post("/validate")
          .contentType(MediaType.APPLICATION_JSON)
          .content(objectMapper.writeValueAsString(request))
      )
      .andExpect(status().isOk())
      .andExpect(
        jsonPath("$.summary.files").value(Matchers.hasSize(feeds.size() + 1))
      )
      .andExpect(
        jsonPath("$.summary.files[?(@.language == 'en')].url")
          .value(
            Matchers.equalTo(
              feeds.stream().map(feed -> feed.get("url")).toList()
            )
          )
      )
      .andExpect(
        jsonPath(
          "$.summary.files[?(@.url == '%s')].errors[*].instancePath",
          north.resolve("station_information.json").toUri()
        )
          .value(Matchers.contains("#/data/stations/0/region_id"))
      )
      .andExpect(
        jsonPath(
          "$.summary.files[?(@.url == '%s')].errors[*]",
          south.resolve("station_information.json").toUri()
        )
          .isEmpty()
      );
  }

  private static Map<String, String> writeFeed(
    Path dir,
    String name,
    String data
  ) throws Exception {
    Path file = dir.resolve(name + ".json");
    String body =
      """
      {"last_updated":1609459200,"ttl":0,"version":"2.3","data":%s}
      """;
    Files.writeString(file, body.formatted(data));
    return Map.of("name", name, "url", file.toUri().toString());
  }

  @Test
  void testValidate_NoAuth_Success() throws Exception {
    // Create request with no auth
    ValidatePostRequest request = new ValidatePostRequest();
    request.setFeedUrl(
      "file://" + testFeedDir.resolve("gbfs.json").toAbsolutePath()
    );

    // Perform the test
    mockMvc
      .perform(
        post("/validate")
          .contentType(MediaType.APPLICATION_JSON)
          .content(objectMapper.writeValueAsString(request))
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.summary").exists());
  }

  @Test
  void testValidate_BasicAuth_Success() throws Exception {
    // Create request with basic auth
    ValidatePostRequest request = new ValidatePostRequest();
    request.setFeedUrl(
      "file://" + testFeedDir.resolve("gbfs.json").toAbsolutePath()
    );

    ValidatePostRequestAuth basicAuth = new ValidatePostRequestAuth();
    basicAuth.setAuthType("basicAuth");
    basicAuth.setUsername("user");
    basicAuth.setPassword("pass");
    request.setAuth(basicAuth);

    // Perform the test
    mockMvc
      .perform(
        post("/validate")
          .contentType(MediaType.APPLICATION_JSON)
          .content(objectMapper.writeValueAsString(request))
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.summary").exists());
  }

  @Test
  void testValidate_BearerTokenAuth_Success() throws Exception {
    // Create request with bearer token auth
    ValidatePostRequest request = new ValidatePostRequest();
    request.setFeedUrl(
      "file://" + testFeedDir.resolve("gbfs.json").toAbsolutePath()
    );

    ValidatePostRequestAuth bearerAuth = new ValidatePostRequestAuth();
    bearerAuth.setAuthType("bearerToken");
    bearerAuth.setToken("token123");
    request.setAuth(bearerAuth);

    // Perform the test
    mockMvc
      .perform(
        post("/validate")
          .contentType(MediaType.APPLICATION_JSON)
          .content(objectMapper.writeValueAsString(request))
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.summary").exists());
  }

  @Test
  void testValidate_OAuthClientCredentials_Success() throws Exception {
    // Create request with OAuth client credentials
    ValidatePostRequest request = new ValidatePostRequest();
    request.setFeedUrl(
      "file://" + testFeedDir.resolve("gbfs.json").toAbsolutePath()
    );

    ValidatePostRequestAuth oauthAuth = new ValidatePostRequestAuth();
    oauthAuth.setAuthType("oauthClientCredentialsGrant");
    oauthAuth.setTokenUrl("https://auth.example.com/token");
    oauthAuth.setClientId("client_id");
    oauthAuth.setClientSecret("client_secret");
    request.setAuth(oauthAuth);

    // Perform the test
    mockMvc
      .perform(
        post("/validate")
          .contentType(MediaType.APPLICATION_JSON)
          .content(objectMapper.writeValueAsString(request))
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.summary").exists());
  }

  @Test
  void testValidate_AuthFailure() throws Exception {
    // Create request with invalid auth
    ValidatePostRequest request = new ValidatePostRequest();
    request.setFeedUrl(
      "file://" + testFeedDir.resolve("gbfs.json").toAbsolutePath()
    );

    ValidatePostRequestAuth basicAuth = new ValidatePostRequestAuth();
    basicAuth.setAuthType("basicAuth");
    basicAuth.setUsername("wrong_user");
    basicAuth.setPassword("wrong_password");
    request.setAuth(basicAuth);

    // Perform the test - with local files, auth doesn't apply, so we expect successful validation
    mockMvc
      .perform(
        post("/validate")
          .contentType(MediaType.APPLICATION_JSON)
          .content(objectMapper.writeValueAsString(request))
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.summary").exists())
      .andExpect(jsonPath("$.summary.files").isNotEmpty());
  }

  @ParameterizedTest
  @ValueSource(
    strings = {
      "{}",
      "{\"url\": \"https://example.com/gbfs.json\"}",
      "{\"feedUrl\": null}",
      "{\"feedUrl\": \"\"}",
      "{\"feedUrl\": \"  \"}",
    }
  )
  void testValidate_MissingFeedUrl_BadRequest(String body) throws Exception {
    mockMvc
      .perform(
        post("/validate").contentType(MediaType.APPLICATION_JSON).content(body)
      )
      .andExpect(status().isBadRequest())
      .andExpect(jsonPath("$.status").value(400))
      .andExpect(jsonPath("$.error").value("Bad Request"))
      .andExpect(jsonPath("$.message").value("feedUrl is required"));
  }

  @Test
  void testValidate_DuplicateJsonKey_ReportsParseError(@TempDir Path dir)
    throws Exception {
    Path systemInfo = dir.resolve("system_information.json");
    Files.writeString(
      systemInfo,
      """
      {
        "last_updated": 1609459200,
        "ttl": 0,
        "version": "2.2",
        "data": {
          "rental_apps": {
            "android": { "store_uri": "https://a.example.com" },
            "android": { "store_uri": "https://b.example.com" }
          }
        }
      }
      """
    );
    Path gbfs = dir.resolve("gbfs.json");
    Files.writeString(
      gbfs,
      String.format(
        """
        {
          "last_updated": 1609459200,
          "ttl": 0,
          "version": "2.2",
          "data": {
            "en": {
              "feeds": [
                { "name": "system_information", "url": "file://%s" }
              ]
            }
          }
        }
        """,
        systemInfo.toAbsolutePath()
      )
    );

    ValidatePostRequest request = new ValidatePostRequest();
    request.setFeedUrl("file://" + gbfs.toAbsolutePath());

    mockMvc
      .perform(
        post("/validate")
          .contentType(MediaType.APPLICATION_JSON)
          .content(objectMapper.writeValueAsString(request))
      )
      .andExpect(status().isOk())
      .andExpect(
        jsonPath(
          "$.summary.files[?(@.name == 'system_information')].systemErrors[*].error"
        )
          .value(Matchers.hasItem("PARSE_ERROR"))
      );
  }

  @Test
  void testValidate_MalformedFeedUrl_BadRequest() throws Exception {
    mockMvc
      .perform(
        post("/validate")
          .contentType(MediaType.APPLICATION_JSON)
          .content("{\"feedUrl\": \"not a url\"}")
      )
      .andExpect(status().isBadRequest())
      .andExpect(jsonPath("$.status").value(400))
      .andExpect(jsonPath("$.error").value("Bad Request"))
      .andExpect(jsonPath("$.message").value("feedUrl is not a valid URL"));
  }

  /**
   * Clients send authType as the discriminator value from the OpenAPI spec. Serializing the
   * generated model with objectMapper, as the tests above do, does not, so these send raw JSON.
   */
  @Test
  void testValidate_RawJsonAuthTypes_Accepted() throws Exception {
    String feedUrl =
      "file://" + testFeedDir.resolve("gbfs.json").toAbsolutePath();
    List<String> auths = List.of(
      "{\"authType\": \"basicAuth\", \"username\": \"user\", \"password\": \"pass\"}",
      "{\"authType\": \"bearerToken\", \"token\": \"token123\"}",
      "{\"authType\": \"oauthClientCredentialsGrant\", \"clientId\": \"id\", \"clientSecret\": \"secret\", \"tokenUrl\": \"https://auth.example.com/token\"}",
      "{\"authType\": \"customHeaders\", \"headers\": [{\"key\": \"X-Api-Key\", \"value\": \"key\"}]}"
    );
    for (String auth : auths) {
      mockMvc
        .perform(
          post("/validate")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
              "{\"feedUrl\": \"" + feedUrl + "\", \"auth\": " + auth + "}"
            )
        )
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.summary.files").isNotEmpty());
    }
  }

  @Test
  void testValidate_MalformedAuth_BadRequest() throws Exception {
    String feedUrl =
      "file://" + testFeedDir.resolve("gbfs.json").toAbsolutePath();
    Map<String, String> reasonByAuth = Map.of(
      "{\"authType\": \"bearerTokne\", \"token\": \"secret\"}",
      "Unsupported auth.authType: bearerTokne",
      "{\"token\": \"secret\"}",
      "auth.authType is required",
      "{\"authType\": \"basicAuth\", \"username\": \"user\"}",
      "Incomplete credentials for auth.authType basicAuth",
      "{\"authType\": \"oauthClientCredentialsGrant\", \"clientId\": \"id\", \"clientSecret\": \"secret\"}",
      "Incomplete credentials for auth.authType oauthClientCredentialsGrant",
      "{\"authType\": \"customHeaders\", \"headers\": [{\"key\": \"\", \"value\": \"\"}]}",
      "at least one header"
    );
    for (Map.Entry<String, String> entry : reasonByAuth.entrySet()) {
      mockMvc
        .perform(
          post("/validate")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
              "{\"feedUrl\": \"" +
              feedUrl +
              "\", \"auth\": " +
              entry.getKey() +
              "}"
            )
        )
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.message", containsString(entry.getValue())))
        .andExpect(jsonPath("$.message", not(containsString("secret"))));
    }
  }
}
