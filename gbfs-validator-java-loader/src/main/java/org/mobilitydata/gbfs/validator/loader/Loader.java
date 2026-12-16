/*
 *
 *  *
 *  *
 *  *  * Licensed under the EUPL, Version 1.2 or – as soon they will be approved by
 *  *  * the European Commission - subsequent versions of the EUPL (the "Licence");
 *  *  * You may not use this work except in compliance with the Licence.
 *  *  * You may obtain a copy of the Licence at:
 *  *  *
 *  *  *   https://joinup.ec.europa.eu/software/page/eupl
 *  *  *
 *  *  * Unless required by applicable law or agreed to in writing, software
 *  *  * distributed under the Licence is distributed on an "AS IS" basis,
 *  *  * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  *  * See the Licence for the specific language governing permissions and
 *  *  * limitations under the Licence.
 *  *
 *
 */

package org.mobilitydata.gbfs.validator.loader;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.ParseException;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.http.message.BasicHeader;
import org.apache.hc.core5.util.Timeout;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.mobilitydata.gbfs.validator.loader.auth.Authentication;
import org.mobilitydata.gbfs.validator.loader.auth.BasicAuth;
import org.mobilitydata.gbfs.validator.loader.auth.BearerTokenAuth;
import org.mobilitydata.gbfs.validator.loader.auth.CustomHeadersAuth;
import org.mobilitydata.gbfs.validator.loader.auth.OAuthClientCredentialsGrantAuth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads GBFS (General Bikeshare Feed Specification) files from HTTP/HTTPS URLs or local file system.
 * Manages HTTP connection pooling and parallel file loading using a thread pool.
 * Thread-safe and designed to be used as a singleton bean.
 */
public class Loader {

  private static final Logger LOGGER = LoggerFactory.getLogger(Loader.class);

  /**
   * Thrown when a redirect is not followed because the request carries credentials or custom
   * headers, which are only sent to the origin they were set for.
   */
  private static final class RedirectBlockedException extends IOException {

    RedirectBlockedException(String message) {
      super(message);
    }
  }

  private final CloseableHttpClient httpClient;
  private final ExecutorService executorService;
  private final Map<String, String> customHeaders;
  private final boolean publicNetworkOnly;
  private final RequestConfig tokenRequestConfig;

  private String getFileName(URI uri) {
    String path = uri.getPath();
    if (path == null || path.isEmpty()) {
      return "unknown_file";
    }
    return new File(path).getName();
  }

  /**
   * Creates a Loader with default configuration.
   * Uses 50 max total connections, 20 max per route, 5 second timeouts, 20 threads, and no custom headers.
   */
  public Loader() {
    this(50, 20, 5, 5, 20, Collections.emptyMap());
  }

  /**
   * Creates a Loader with custom configuration.
   *
   * @param maxTotalConnections maximum number of total HTTP connections in the pool
   * @param maxConnectionsPerRoute maximum number of connections per route
   * @param connectTimeoutSeconds connection timeout in seconds
   * @param responseTimeoutSeconds response timeout in seconds
   * @param threadPoolSize number of threads for parallel loading
   * @param customHeaders custom HTTP headers to include in all requests
   */
  public Loader(
    int maxTotalConnections,
    int maxConnectionsPerRoute,
    int connectTimeoutSeconds,
    int responseTimeoutSeconds,
    int threadPoolSize,
    Map<String, String> customHeaders
  ) {
    this(
      maxTotalConnections,
      maxConnectionsPerRoute,
      connectTimeoutSeconds,
      responseTimeoutSeconds,
      threadPoolSize,
      customHeaders,
      false
    );
  }

  /**
   * Creates a Loader with custom configuration.
   *
   * @param maxTotalConnections maximum number of total HTTP connections in the pool
   * @param maxConnectionsPerRoute maximum number of connections per route
   * @param connectTimeoutSeconds connection timeout in seconds
   * @param responseTimeoutSeconds response timeout in seconds
   * @param threadPoolSize number of threads for parallel loading
   * @param customHeaders custom HTTP headers to include in all requests. Unless publicNetworkOnly
   *     is true, they are treated like credentials: a redirect to another origin is not followed.
   * @param publicNetworkOnly when true, only http(s) URLs on public internet addresses are
   *     loaded: local files and hosts resolving to private, loopback or link-local addresses
   *     are rejected, including feed URLs listed in the discovery file and redirect targets.
   *     Enable it when the URLs come from untrusted callers, as in the HTTP API.
   */
  public Loader(
    int maxTotalConnections,
    int maxConnectionsPerRoute,
    int connectTimeoutSeconds,
    int responseTimeoutSeconds,
    int threadPoolSize,
    Map<String, String> customHeaders,
    boolean publicNetworkOnly
  ) {
    this(
      maxTotalConnections,
      maxConnectionsPerRoute,
      connectTimeoutSeconds,
      responseTimeoutSeconds,
      threadPoolSize,
      customHeaders,
      publicNetworkOnly,
      new PublicAddressDnsResolver()
    );
  }

  /** Lets tests replace the resolver used when publicNetworkOnly is true. */
  Loader(
    int maxTotalConnections,
    int maxConnectionsPerRoute,
    int connectTimeoutSeconds,
    int responseTimeoutSeconds,
    int threadPoolSize,
    Map<String, String> customHeaders,
    boolean publicNetworkOnly,
    DnsResolver publicNetworkResolver
  ) {
    this.customHeaders =
      customHeaders != null ? customHeaders : new HashMap<>();
    this.publicNetworkOnly = publicNetworkOnly;

    PoolingHttpClientConnectionManagerBuilder connectionManagerBuilder =
      PoolingHttpClientConnectionManagerBuilder
        .create()
        .setMaxConnTotal(maxTotalConnections)
        .setMaxConnPerRoute(maxConnectionsPerRoute);
    if (publicNetworkOnly) {
      connectionManagerBuilder.setDnsResolver(publicNetworkResolver);
    }
    PoolingHttpClientConnectionManager connectionManager =
      connectionManagerBuilder.build();

    RequestConfig requestConfig = RequestConfig
      .custom()
      .setConnectTimeout(Timeout.of(connectTimeoutSeconds, TimeUnit.SECONDS))
      .setResponseTimeout(Timeout.of(responseTimeoutSeconds, TimeUnit.SECONDS))
      .build();
    // A redirect of the token POST would resend the client secret in the body to the new location
    // (307/308), so a token endpoint has to answer directly.
    tokenRequestConfig =
      RequestConfig.copy(requestConfig).setRedirectsEnabled(false).build();

    httpClient =
      HttpClients
        .custom()
        .setConnectionManager(connectionManager)
        .setDefaultRequestConfig(requestConfig)
        .build();

    executorService = Executors.newFixedThreadPool(threadPoolSize);
  }

  /**
   * Loads GBFS files from the given discovery file URL without authentication.
   *
   * @param discoveryURIString URL or file path to the GBFS discovery file
   * @return list of loaded files with their content and metadata
   * @throws IOException if an error occurs during loading
   */
  public List<LoadedFile> load(String discoveryURIString) throws IOException {
    return load(discoveryURIString, null);
  }

  /**
   * Loads GBFS files from the given discovery file URL with authentication.
   *
   * @param discoveryURIString URL or file path to the GBFS discovery file
   * @param auth authentication credentials for protected feeds, or null for public feeds
   * @return list of loaded files with their content and metadata
   * @throws IOException if an error occurs during loading
   */
  public List<LoadedFile> load(String discoveryURIString, Authentication auth)
    throws IOException {
    URI discoveryURI = URI.create(discoveryURIString);
    LoadedFile discoveryLoadedFile = loadFile(discoveryURI, auth);

    if (discoveryLoadedFile.fileContents() == null) {
      List<LoadedFile> loadedFiles = new ArrayList<>();
      loadedFiles.add(discoveryLoadedFile);
      return loadedFiles;
    }

    ByteArrayOutputStream discoveryFileCopy = new ByteArrayOutputStream();
    org.apache.commons.io.IOUtils.copy(
      discoveryLoadedFile.fileContents(),
      discoveryFileCopy
    );
    byte[] discoveryFileBytes = discoveryFileCopy.toByteArray();
    discoveryLoadedFile.fileContents().close();

    JSONObject discoveryFileJson = new JSONObject(
      new JSONTokener(new ByteArrayInputStream(discoveryFileBytes))
    );
    // Default to version 1.0 if no version field is present (as in GBFS v1.0)
    String version = discoveryFileJson.optString("version", "1.0");

    List<LoadedFile> loadedFiles = new ArrayList<>();
    // Normalize discovery file name to "gbfs" (without extension) for validator compatibility
    String discoveryFileName = discoveryLoadedFile
      .fileName()
      .replaceFirst("\\.json$", "");
    loadedFiles.add(
      new LoadedFile(
        discoveryFileName,
        discoveryLoadedFile.url(),
        new ByteArrayInputStream(discoveryFileBytes),
        discoveryLoadedFile.language(),
        discoveryLoadedFile.loaderErrors()
      )
    );

    // Match release candidates too ("3.2-RC", "3.1-RC3"): String.matches needs the whole string to match
    if (version.matches("^3\\.\\d+(-RC\\d*)?$")) {
      loadedFiles.addAll(
        getV3Files(discoveryFileJson, loadedFiles.get(0), auth)
      );
    } else {
      loadedFiles.addAll(
        getPreV3Files(discoveryFileJson, loadedFiles.get(0), auth)
      );
    }

    return loadedFiles;
  }

  private List<LoadedFile> getV3Files(
    JSONObject discoveryFileJson,
    LoadedFile gbfsLoadedFile,
    Authentication auth
  ) {
    List<LoadedFile> loadedFeedFiles = new ArrayList<>();

    try {
      List<CompletableFuture<LoadedFile>> futures = discoveryFileJson
        .getJSONObject("data")
        .getJSONArray("feeds")
        .toList()
        .stream()
        .map(feed -> {
          @SuppressWarnings("unchecked")
          Map<String, Object> feedMap = (Map<String, Object>) feed;
          String url = (String) feedMap.get("url");
          String name = (String) feedMap.get("name");

          return CompletableFuture.supplyAsync(
            () -> {
              LoadedFile loadedFile = loadFile(URI.create(url), auth);
              return new LoadedFile(
                name,
                url,
                loadedFile.fileContents(),
                loadedFile.language(),
                loadedFile.loaderErrors()
              );
            },
            executorService
          );
        })
        .toList();
      loadedFeedFiles.addAll(
        futures.stream().map(CompletableFuture::join).toList()
      );
    } catch (Exception e) {
      // If we can't parse the discovery file structure, return empty list
      // so the discovery file itself can be validated and report proper errors
    }

    return loadedFeedFiles;
  }

  private List<LoadedFile> getPreV3Files(
    JSONObject discoveryFileJson,
    LoadedFile gbfsLoadedFile,
    Authentication auth
  ) {
    List<LoadedFile> loadedFeedFiles = new ArrayList<>();
    List<CompletableFuture<LoadedFile>> futures = new ArrayList<>();

    try {
      discoveryFileJson
        .getJSONObject("data")
        .keys()
        .forEachRemaining(languageKey -> {
          discoveryFileJson
            .getJSONObject("data")
            .getJSONObject(languageKey)
            .getJSONArray("feeds")
            .toList()
            .forEach(feed -> {
              @SuppressWarnings("unchecked")
              Map<String, Object> feedMap = (Map<String, Object>) feed;
              String url = (String) feedMap.get("url");
              String name = (String) feedMap.get("name");

              futures.add(
                CompletableFuture.supplyAsync(
                  () -> {
                    LoadedFile loadedFile = loadFile(URI.create(url), auth);
                    return new LoadedFile(
                      name,
                      url,
                      loadedFile.fileContents(),
                      languageKey,
                      loadedFile.loaderErrors()
                    );
                  },
                  executorService
                )
              );
            });
        });

      loadedFeedFiles.addAll(
        futures.stream().map(CompletableFuture::join).toList()
      );
    } catch (Exception e) {
      // If we can't parse the discovery file structure, return empty list
      // so the discovery file itself can be validated and report proper errors
    }

    return loadedFeedFiles;
  }

  private LoadedFile loadFile(URI fileURI, Authentication auth) {
    String fileName = getFileName(fileURI);
    String url = fileURI.toString();

    if ("file".equals(fileURI.getScheme())) {
      if (publicNetworkOnly) {
        List<LoaderError> errors = new ArrayList<>();
        errors.add(
          new LoaderError(
            "UNSUPPORTED_SCHEME",
            "Local files are not allowed, use an http or https URL"
          )
        );
        return new LoadedFile(fileName, url, null, null, errors);
      }
      try {
        InputStream stream = getFileInputStream(fileURI);
        return new LoadedFile(fileName, url, stream, null, new ArrayList<>());
      } catch (FileNotFoundException e) {
        List<LoaderError> errors = new ArrayList<>();
        errors.add(new LoaderError("FILE_NOT_FOUND", e.getMessage()));
        return new LoadedFile(fileName, url, null, null, errors);
      }
    } else if (
      "https".equals(fileURI.getScheme()) || "http".equals(fileURI.getScheme())
    ) {
      try {
        InputStream stream = getHTTPInputStream(fileURI, auth);
        return new LoadedFile(fileName, url, stream, null, new ArrayList<>());
      } catch (RedirectBlockedException e) {
        List<LoaderError> errors = new ArrayList<>();
        errors.add(new LoaderError("REDIRECT_BLOCKED", e.getMessage()));
        return new LoadedFile(fileName, url, null, null, errors);
      } catch (IOException e) {
        List<LoaderError> errors = new ArrayList<>();
        errors.add(new LoaderError("CONNECTION_ERROR", e.getMessage()));
        return new LoadedFile(fileName, url, null, null, errors);
      } catch (ParseException e) { // Catch ParseException from getHTTPInputStream
        List<LoaderError> errors = new ArrayList<>();
        errors.add(new LoaderError("PARSE_ERROR", e.getMessage()));
        return new LoadedFile(fileName, url, null, null, errors);
      }
    }

    List<LoaderError> errors = new ArrayList<>();
    errors.add(
      new LoaderError(
        "UNSUPPORTED_SCHEME",
        "Scheme not supported: " + fileURI.getScheme()
      )
    );
    return new LoadedFile(fileName, url, null, null, errors);
  }

  private static FileInputStream getFileInputStream(URI fileURI)
    throws FileNotFoundException {
    return new FileInputStream(new File(fileURI));
  }

  private InputStream getHTTPInputStream(URI fileURI, Authentication auth)
    throws IOException, ParseException {
    HttpGet httpGet = new HttpGet(fileURI);

    // Sensitive headers make HttpClient refuse redirects to another origin instead of forwarding
    // them there; Authorization is treated that way by name. With publicNetworkOnly the headers
    // already go to any URL a caller supplies, so they cannot be secrets and redirects keep working.
    boolean customHeadersSensitive = !publicNetworkOnly;
    customHeaders.forEach((name, value) ->
      httpGet.setHeader(new BasicHeader(name, value, customHeadersSensitive))
    );

    if (auth != null) {
      if (auth instanceof BasicAuth basicAuth) {
        String authHeader =
          "Basic " +
          Base64
            .getEncoder()
            .encodeToString(
              (
                basicAuth.getUsername() + ":" + basicAuth.getPassword()
              ).getBytes()
            );
        httpGet.setHeader(HttpHeaders.AUTHORIZATION, authHeader);
      } else if (auth instanceof BearerTokenAuth bearerAuth) {
        httpGet.setHeader(
          HttpHeaders.AUTHORIZATION,
          "Bearer " + bearerAuth.getToken()
        );
      } else if (auth instanceof OAuthClientCredentialsGrantAuth oauth) {
        try {
          String token = fetchOAuthToken(
            oauth.getTokenUrl(),
            oauth.getClientId(),
            oauth.getClientSecret()
          );
          httpGet.setHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        } catch (Exception e) {
          throw new IOException(
            "OAuth token fetch failed: " + e.getMessage(),
            e
          );
        }
      } else if (auth instanceof CustomHeadersAuth customHeadersAuth) {
        // Sent as sensitive headers, so they are never forwarded to another origin on redirect.
        // They replace any configured custom header of the same name.
        customHeadersAuth
          .getHeaders()
          .forEach((name, value) ->
            httpGet.setHeader(new BasicHeader(name, value, true))
          );
      }
    }

    HttpClientContext context = HttpClientContext.create();
    try (
      CloseableHttpResponse response = httpClient.execute(httpGet, context)
    ) {
      if (response.getCode() >= 300) {
        EntityUtils.consumeQuietly(response.getEntity());
        if (
          auth != null || (customHeadersSensitive && !customHeaders.isEmpty())
        ) {
          checkRedirectNotBlocked(fileURI, response, context);
        }
        throw new IOException(
          "HTTP error fetching file: " +
          response.getCode() +
          " " +
          response.getReasonPhrase()
        );
      }
      String content = EntityUtils.toString(response.getEntity());
      return new ByteArrayInputStream(content.getBytes());
    }
  }

  /**
   * Throws RedirectBlockedException when the response is a redirect to another origin, which
   * HttpClient did not follow because the request carries credentials or custom headers.
   */
  private static void checkRedirectNotBlocked(
    URI requestURI,
    CloseableHttpResponse response,
    HttpClientContext context
  ) throws RedirectBlockedException {
    int code = response.getCode();
    Header location = response.getFirstHeader(HttpHeaders.LOCATION);
    boolean followable =
      code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    if (!followable || location == null) {
      return;
    }
    List<URI> followed = context.getRedirectLocations().getAll();
    URI current = followed.isEmpty()
      ? requestURI
      : followed.get(followed.size() - 1);
    URI target;
    try {
      target = current.resolve(location.getValue());
    } catch (IllegalArgumentException e) {
      return;
    }
    String from = origin(current);
    String to = origin(target);
    if (from.equalsIgnoreCase(to)) {
      return;
    }
    LOGGER.warn(
      "Redirect from {} to {} not followed: credentials and custom headers are only sent to the requested origin",
      from,
      to
    );
    throw new RedirectBlockedException(
      "HTTP " +
      code +
      " redirect from " +
      from +
      " to " +
      to +
      " was not followed: credentials and custom headers are only sent to the requested origin. " +
      "Use the final URL as the feed URL."
    );
  }

  /** Scheme, host and port only, so paths and query strings, which may carry tokens, are not exposed. */
  private static String origin(URI uri) {
    int port = uri.getPort();
    if (port == -1) {
      port = "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }
    return uri.getScheme() + "://" + uri.getHost() + ":" + port;
  }

  private String fetchOAuthToken(
    String tokenUrl,
    String clientId,
    String clientSecret
  ) throws IOException, ParseException {
    HttpPost tokenRequest = new HttpPost(tokenUrl);
    tokenRequest.setConfig(tokenRequestConfig);
    tokenRequest.setHeader("Content-Type", "application/x-www-form-urlencoded");
    String body =
      "grant_type=client_credentials&client_id=" +
      clientId +
      "&client_secret=" +
      clientSecret;
    tokenRequest.setEntity(new StringEntity(body));

    try (CloseableHttpResponse response = httpClient.execute(tokenRequest)) {
      if (response.getCode() >= 300) {
        EntityUtils.consumeQuietly(response.getEntity());
        throw new IOException(
          "OAuth token request failed: " +
          response.getCode() +
          " " +
          response.getReasonPhrase()
        );
      }
      String responseString = EntityUtils.toString(response.getEntity());
      JSONObject jsonResponse = new JSONObject(responseString);
      if (!jsonResponse.has("access_token")) {
        throw new IOException(
          "OAuth token response did not contain access_token"
        );
      }
      return jsonResponse.getString("access_token");
    }
  }

  /**
   * Closes the HTTP client and shuts down the thread pool.
   * Attempts graceful shutdown with a 5-second timeout before forcing termination.
   *
   * @throws IOException if an error occurs closing the HTTP client
   */
  public void close() throws IOException {
    if (httpClient != null) {
      httpClient.close();
    }

    if (executorService != null && !executorService.isShutdown()) {
      executorService.shutdown();
      try {
        if (!executorService.awaitTermination(5, TimeUnit.SECONDS)) {
          executorService.shutdownNow();
        }
      } catch (InterruptedException e) {
        executorService.shutdownNow();
        Thread.currentThread().interrupt();
      }
    }
  }
}
