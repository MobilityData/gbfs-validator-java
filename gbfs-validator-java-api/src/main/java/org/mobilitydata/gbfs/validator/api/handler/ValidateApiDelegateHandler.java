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

package org.mobilitydata.gbfs.validator.api.handler;

import com.google.common.collect.Multimap;
import com.google.common.collect.MultimapBuilder;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.mobilitydata.gbfs.validation.GbfsValidator;
import org.mobilitydata.gbfs.validation.GbfsValidatorFactory;
import org.mobilitydata.gbfs.validation.model.FileValidationError;
import org.mobilitydata.gbfs.validation.model.FileValidationResult;
import org.mobilitydata.gbfs.validation.model.ValidatorError;
import org.mobilitydata.gbfs.validator.api.gen.ValidateApiDelegate;
import org.mobilitydata.gbfs.validator.api.model.FileError;
import org.mobilitydata.gbfs.validator.api.model.GbfsFile;
import org.mobilitydata.gbfs.validator.api.model.HttpHeader;
import org.mobilitydata.gbfs.validator.api.model.SystemError;
import org.mobilitydata.gbfs.validator.api.model.ValidatePostRequest;
import org.mobilitydata.gbfs.validator.api.model.ValidatePostRequestAuth;
import org.mobilitydata.gbfs.validator.api.model.ValidationResultSummary;
import org.mobilitydata.gbfs.validator.loader.LoadedFile;
import org.mobilitydata.gbfs.validator.loader.Loader;
import org.mobilitydata.gbfs.validator.loader.LoaderError;
import org.mobilitydata.gbfs.validator.loader.auth.Authentication;
import org.mobilitydata.gbfs.validator.loader.auth.CustomHeadersAuth;
import org.openapitools.jackson.nullable.JsonNullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Service implementation for GBFS validation API operations.
 * Handles validation requests by loading GBFS files and running them through the validator.
 */
@Service
public class ValidateApiDelegateHandler implements ValidateApiDelegate {

  private static final Logger logger = LoggerFactory.getLogger(
    ValidateApiDelegateHandler.class
  );

  private static final List<String> SUPPORTED_AUTH_TYPES = List.of(
    "basicAuth",
    "bearerToken",
    "oauthClientCredentialsGrant",
    "customHeaders"
  );

  private final Loader loader;
  private final VersionProvider versionProvider;

  /**
   * Creates a new validation handler.
   *
   * @param loader the GBFS file loader to use
   * @param versionProvider provides access to application version information
   */
  public ValidateApiDelegateHandler(
    Loader loader,
    VersionProvider versionProvider
  ) {
    this.loader = loader;
    this.versionProvider = versionProvider;
  }

  /**
   * Cleans up resources when the service is destroyed.
   * Closes the loader's HTTP client and thread pool.
   */
  @PreDestroy
  public void destroy() {
    try {
      if (loader != null) {
        loader.close();
      }
    } catch (IOException e) {
      logger.error("Error closing Loader", e);
    }
  }

  /**
   * Validates a GBFS feed by loading all files and running validation.
   *
   * @param validatePostRequest the validation request containing feed URL and optional authentication
   * @return validation results with file-level errors and system errors
   * @throws ResponseStatusException with status 400 if the feed URL is missing or malformed
   */
  @Override
  public ResponseEntity<org.mobilitydata.gbfs.validator.api.model.ValidationResult> validatePost(
    ValidatePostRequest validatePostRequest
  ) {
    logger.debug(
      "Received request for url: {}",
      validatePostRequest.getFeedUrl()
    );
    checkFeedUrl(validatePostRequest.getFeedUrl());
    try {
      Authentication loaderAuth = getAuthentication(validatePostRequest);

      List<LoadedFile> allLoadedFiles = loader.load(
        validatePostRequest.getFeedUrl(),
        loaderAuth
      );

      logger.debug("Loaded files: {}", allLoadedFiles.size());

      Multimap<String, LoadedFile> filesByLanguage = MultimapBuilder
        .hashKeys()
        .arrayListValues()
        .build();
      for (LoadedFile loadedFile : allLoadedFiles) {
        String langKey = loadedFile.language() != null
          ? loadedFile.language()
          : "default_lang";
        filesByLanguage.put(langKey, loadedFile);
      }

      GbfsValidator validator = GbfsValidatorFactory.getGbfsJsonValidator();
      List<org.mobilitydata.gbfs.validator.api.model.ValidationResult> resultsPerLanguage =
        new ArrayList<>();

      filesByLanguage
        .asMap()
        .forEach((languageKey, loadedFilesForLang) -> {
          logger.debug("Processing language group: {}", languageKey);
          List<LoadedFile> currentLanguageLoadedFiles = new ArrayList<>(
            loadedFilesForLang
          );
          resultsPerLanguage.add(
            validateLanguage(
              validator,
              currentLanguageLoadedFiles,
              "default_lang".equals(languageKey) ? null : languageKey
            )
          );
          logger.debug(
            "Processed {} files for language group: {}",
            currentLanguageLoadedFiles.size(),
            languageKey
          );
        });

      return ResponseEntity.ok(mergeValidationResults(resultsPerLanguage));
    } catch (IOException e) {
      logger.error("IOException during validation process", e);
      throw new RuntimeException(e);
    }
  }

  private static List<List<LoadedFile>> groupBySystem(List<LoadedFile> files) {
    // A single system can publish its files on different paths or hosts.
    // Only split a language if it has distinct system_information URLs.
    long systemCount = files
      .stream()
      .filter(file -> "system_information".equals(file.fileName()))
      .map(LoadedFile::url)
      .distinct()
      .limit(2)
      .count();
    if (systemCount < 2) {
      return List.of(files);
    }

    Map<String, List<LoadedFile>> bySystem = new LinkedHashMap<>();
    for (LoadedFile file : files) {
      bySystem
        .computeIfAbsent(systemKey(file), key -> new ArrayList<>())
        .add(file);
    }
    return new ArrayList<>(bySystem.values());
  }

  // Use the sibling gbfs URL as a key without fetching it. This keeps
  // both /oslo/station_status.json and /station_status?city=oslo layouts
  // distinct by city. Shared files at the root are validated once.
  private static String systemKey(LoadedFile file) {
    String url = file.url();
    String name = file.fileName();
    int index = name == null ? -1 : url.lastIndexOf(name);
    if (index < 0) {
      return url;
    }
    return (
      url.substring(0, index) + "gbfs" + url.substring(index + name.length())
    );
  }

  private static void checkFeedUrl(String feedUrl) {
    if (feedUrl == null || feedUrl.isBlank()) {
      throw new ResponseStatusException(
        HttpStatus.BAD_REQUEST,
        "feedUrl is required"
      );
    }
    try {
      new URI(feedUrl);
    } catch (URISyntaxException e) {
      throw new ResponseStatusException(
        HttpStatus.BAD_REQUEST,
        "feedUrl is not a valid URL",
        e
      );
    }
  }

  /**
   * Maps the request's auth object to loader authentication, or null when the request has none.
   *
   * @throws ResponseStatusException with status 400 when authType is missing or unsupported, or
   *     the credentials for it are incomplete or invalid, so they are never silently ignored
   */
  private static Authentication getAuthentication(
    ValidatePostRequest validatePostRequest
  ) {
    ValidatePostRequestAuth apiAuth = validatePostRequest.getAuth();
    if (apiAuth == null) {
      return null;
    }

    String authType = apiAuth.getAuthType();
    if (authType == null || authType.isBlank()) {
      throw badRequest(
        "auth.authType is required: one of " + SUPPORTED_AUTH_TYPES
      );
    }
    return switch (authType) {
      case "basicAuth" -> {
        requireFields(authType, apiAuth.getUsername(), apiAuth.getPassword());
        yield new org.mobilitydata.gbfs.validator.loader.auth.BasicAuth(
          apiAuth.getUsername(),
          apiAuth.getPassword()
        );
      }
      case "bearerToken" -> {
        requireFields(authType, apiAuth.getToken());
        yield new org.mobilitydata.gbfs.validator.loader.auth.BearerTokenAuth(
          apiAuth.getToken()
        );
      }
      case "oauthClientCredentialsGrant" -> {
        requireFields(
          authType,
          apiAuth.getClientId(),
          apiAuth.getClientSecret(),
          apiAuth.getTokenUrl()
        );
        yield new org.mobilitydata.gbfs.validator.loader.auth.OAuthClientCredentialsGrantAuth(
          apiAuth.getClientId(),
          apiAuth.getClientSecret(),
          apiAuth.getTokenUrl()
        );
      }
      case "customHeaders" -> getCustomHeadersAuthentication(
        apiAuth.getHeaders()
      );
      default -> throw badRequest(
        "Unsupported auth.authType: " +
        authType +
        ". Expected one of " +
        SUPPORTED_AUTH_TYPES
      );
    };
  }

  private static void requireFields(String authType, String... values) {
    for (String value : values) {
      if (value == null) {
        throw badRequest(
          "Incomplete credentials for auth.authType " +
          authType +
          ", see the API specification for its required fields"
        );
      }
    }
  }

  private static ResponseStatusException badRequest(String reason) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
  }

  /**
   * Maps the request's custom headers to loader authentication. Entries without a key, such as
   * unused rows of a form, are skipped, but at least one header must remain.
   *
   * @throws ResponseStatusException with status 400 when no header remains, or a header name or
   *     value is invalid
   */
  private static Authentication getCustomHeadersAuthentication(
    List<HttpHeader> apiHeaders
  ) {
    Map<String, String> headers = new LinkedHashMap<>();
    if (apiHeaders != null) {
      for (HttpHeader header : apiHeaders) {
        if (
          header != null &&
          header.getKey() != null &&
          !header.getKey().isBlank()
        ) {
          headers.put(header.getKey().strip(), header.getValue());
        }
      }
    }
    try {
      return new CustomHeadersAuth(headers);
    } catch (IllegalArgumentException e) {
      throw badRequest(e.getMessage());
    }
  }

  private org.mobilitydata.gbfs.validator.api.model.ValidationResult mergeValidationResults(
    List<org.mobilitydata.gbfs.validator.api.model.ValidationResult> results
  ) {
    if (results.isEmpty()) {
      org.mobilitydata.gbfs.validator.api.model.ValidationResult emptyApiResult =
        new org.mobilitydata.gbfs.validator.api.model.ValidationResult();
      ValidationResultSummary emptySummary = new ValidationResultSummary();
      emptySummary.setValidatorVersion(versionProvider.getVersion());
      emptySummary.setFiles(new ArrayList<>());
      emptyApiResult.setSummary(emptySummary);
      return emptyApiResult;
    }

    org.mobilitydata.gbfs.validator.api.model.ValidationResult mergedResult =
      new org.mobilitydata.gbfs.validator.api.model.ValidationResult();
    ValidationResultSummary summary = new ValidationResultSummary();
    summary.setValidatorVersion(
      results.get(0).getSummary().getValidatorVersion()
    );
    List<GbfsFile> allFiles = new ArrayList<>();
    results.forEach(result -> {
      if (
        result.getSummary() != null && result.getSummary().getFiles() != null
      ) {
        allFiles.addAll(result.getSummary().getFiles());
      }
    });

    summary.setFiles(allFiles);

    mergedResult.setSummary(summary);
    return mergedResult;
  }

  private org.mobilitydata.gbfs.validator.api.model.ValidationResult validateLanguage(
    GbfsValidator validator,
    List<LoadedFile> files,
    String language
  ) {
    // Results must follow the discovery order even if systems are interleaved.
    // Map each system to API files before validating the next one, so we don't
    // retain all of the validator's copies of the feed contents.
    Map<LoadedFile, GbfsFile> results = new IdentityHashMap<>();
    for (List<LoadedFile> system : groupBySystem(files)) {
      Map<String, InputStream> inputs = new HashMap<>();
      for (LoadedFile file : system) {
        if (file.fileContents() != null) {
          inputs.put(file.fileName(), file.fileContents());
        }
      }
      var validated = validator.validate(inputs).files();
      mapFiles(system, validated, language, results);
    }

    ValidationResultSummary validationResultSummary =
      new ValidationResultSummary();
    validationResultSummary.setValidatorVersion(versionProvider.getVersion());
    validationResultSummary.setFiles(files.stream().map(results::get).toList());

    org.mobilitydata.gbfs.validator.api.model.ValidationResult apiResult =
      new org.mobilitydata.gbfs.validator.api.model.ValidationResult();
    apiResult.setSummary(validationResultSummary);
    return apiResult;
  }

  private void mapFiles(
    List<LoadedFile> files,
    Map<String, FileValidationResult> validatedFileResultsMap,
    String language,
    Map<LoadedFile, GbfsFile> results
  ) {
    for (LoadedFile loadedFile : files) {
      GbfsFile apiFile = new GbfsFile();
      apiFile.setName(loadedFile.fileName());
      apiFile.setUrl(loadedFile.url());

      List<SystemError> combinedApiSystemErrors = new ArrayList<>();

      List<LoaderError> loaderSystemErrors = loadedFile.loaderErrors();
      if (loaderSystemErrors != null && !loaderSystemErrors.isEmpty()) {
        combinedApiSystemErrors.addAll(
          mapLoaderSystemErrorsToApi(loaderSystemErrors)
        );
      }

      FileValidationResult validationResult = validatedFileResultsMap.get(
        loadedFile.fileName()
      );

      if (validationResult != null) {
        apiFile.setSchema(validationResult.schema());
        apiFile.setVersion(validationResult.version());
        apiFile.setErrors(mapFileValidationErrors(validationResult.errors()));

        List<ValidatorError> validatorSystemErrors =
          validationResult.validatorErrors();
        if (validatorSystemErrors != null && !validatorSystemErrors.isEmpty()) {
          combinedApiSystemErrors.addAll(
            mapValidatorSystemErrorsToApi(validatorSystemErrors)
          );
        }
      } else {
        apiFile.setErrors(new ArrayList<>());
      }

      apiFile.setSystemErrors(combinedApiSystemErrors);

      // The discovery file itself has no language, but a feed listed under a
      // language (pre-v3 feeds list gbfs.json under each one) does.
      if (
        language == null &&
        (
          loadedFile.fileName().equals("gbfs.json") ||
          loadedFile.fileName().equals("gbfs")
        )
      ) {
        apiFile.setLanguage(null);
      } else {
        apiFile.setLanguage(JsonNullable.of(language));
      }
      results.put(loadedFile, apiFile);
    }
  }

  private List<SystemError> mapLoaderSystemErrorsToApi(
    List<LoaderError> loaderSystemErrors
  ) {
    if (loaderSystemErrors == null) {
      return new ArrayList<>();
    }
    return loaderSystemErrors
      .stream()
      .map(loaderError -> {
        SystemError apiError = new SystemError();
        apiError.setError(loaderError.error());
        apiError.setMessage(loaderError.message());
        return apiError;
      })
      .toList();
  }

  private List<SystemError> mapValidatorSystemErrorsToApi(
    List<ValidatorError> validatorSystemErrors
  ) {
    if (validatorSystemErrors == null) {
      return new ArrayList<>();
    }
    return validatorSystemErrors
      .stream()
      .map(validatorError -> {
        SystemError apiError = new SystemError();
        apiError.setError(validatorError.error());
        apiError.setMessage(validatorError.message());
        return apiError;
      })
      .toList();
  }

  private List<FileError> mapFileValidationErrors(
    List<FileValidationError> errors
  ) {
    if (errors == null) {
      return new ArrayList<>();
    }
    return errors
      .stream()
      .map(error -> {
        var mapped = new FileError();
        mapped.setMessage(error.message());
        mapped.setInstancePath(error.violationPath());
        mapped.setSchemaPath(error.schemaPath());
        mapped.setKeyword(error.keyword());
        return mapped;
      })
      .toList();
  }
}
