package org.mobilitydata.gbfs.validator.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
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
import org.junit.jupiter.params.provider.CsvSource;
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

  @ParameterizedTest
  @CsvSource(
    {
      "3.1, 3.1, 3.1, 3.1",
      "3.2-RC, 3.2-RC, 3.2-RC, 3.2-RC",
      "3.1-RC3, 3.1-RC2, 3.1, 3.1",
      "3.1-RC, 3.1-RC99, 3.1, 3.1",
      "3.2-RC1, 3.2-RC12, 3.2-RC, 3.2-RC",
      "3.1-RC2, 3.2-RC2, 3.1, 3.2-RC",
    }
  )
  void testValidate_SupportedVersion(
    String discoveryVersion,
    String systemVersion,
    String discoverySchemaVersion,
    String systemSchemaVersion,
    @TempDir Path feedDir
  ) throws Exception {
    Path gbfs = writeV3Feed(feedDir, discoveryVersion, systemVersion);

    mockMvc
      .perform(
        post("/validate")
          .contentType(MediaType.APPLICATION_JSON)
          .content(
            objectMapper.writeValueAsString(Map.of("feedUrl", gbfs.toUri()))
          )
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.summary.files", hasSize(3)))
      .andExpect(
        jsonPath(
          "$.summary.files[?(@.name == 'gbfs')].version",
          contains(discoveryVersion)
        )
      )
      .andExpect(
        jsonPath(
          "$.summary.files[?(@.name == 'gbfs')].validatedVersion",
          contains(discoverySchemaVersion)
        )
      )
      .andExpect(
        jsonPath(
          "$.summary.files[?(@.name == 'system_information')].version",
          contains(systemVersion)
        )
      )
      .andExpect(
        jsonPath(
          "$.summary.files[?(@.name == 'system_information')].validatedVersion",
          contains(systemSchemaVersion)
        )
      )
      .andExpect(jsonPath("$.summary.files[*].errors[*]").isEmpty())
      .andExpect(jsonPath("$.summary.files[*].systemErrors[*]").isEmpty());
  }

  @ParameterizedTest
  @CsvSource(
    { "3.9-RC2, 3.1, 3.9-RC2", "3.1, 3.9-RC2, 3.9-RC2", "9.9, 3.1, 9.9" }
  )
  void testValidate_UnsupportedVersion(
    String discoveryVersion,
    String systemVersion,
    String unsupportedVersion,
    @TempDir Path feedDir
  ) throws Exception {
    Path gbfs = writeV3Feed(feedDir, discoveryVersion, systemVersion);

    mockMvc
      .perform(
        post("/validate")
          .contentType(MediaType.APPLICATION_JSON)
          .content(
            objectMapper.writeValueAsString(Map.of("feedUrl", gbfs.toUri()))
          )
      )
      .andExpect(status().isBadRequest())
      .andExpect(jsonPath("$.status").value(400))
      .andExpect(jsonPath("$.error").value("Bad Request"))
      .andExpect(
        jsonPath("$.message")
          .value("Unsupported GBFS version: " + unsupportedVersion)
      );
  }

  private static Path writeV3Feed(
    Path feedDir,
    String discoveryVersion,
    String systemVersion
  ) throws Exception {
    Path system = Files.writeString(
      feedDir.resolve("system_information.json"),
      """
      {
        "last_updated": "2023-07-17T13:34:13+02:00",
        "ttl": 0,
        "version": "%s",
        "data": {
          "system_id": "test_system",
          "languages": ["en"],
          "name": [{"text": "Test Bike Share", "language": "en"}],
          "opening_hours": "24/7",
          "feed_contact_email": "test@example.com",
          "timezone": "America/New_York"
        }
      }
      """.formatted(
          systemVersion
        )
    );
    Path vehicles = Files.writeString(
      feedDir.resolve("vehicle_status.json"),
      """
      {
        "last_updated": "2023-07-17T13:34:13+02:00",
        "ttl": 0,
        "version": "%s",
        "data": {"vehicles": []}
      }
      """.formatted(
          discoveryVersion
        )
    );
    return Files.writeString(
      feedDir.resolve("gbfs.json"),
      """
      {
        "last_updated": "2023-07-17T13:34:13+02:00",
        "ttl": 0,
        "version": "%s",
        "data": {
          "feeds": [
            {"name": "system_information", "url": "%s"},
            {"name": "vehicle_status", "url": "%s"}
          ]
        }
      }
      """.formatted(
          discoveryVersion,
          system.toUri(),
          vehicles.toUri()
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
