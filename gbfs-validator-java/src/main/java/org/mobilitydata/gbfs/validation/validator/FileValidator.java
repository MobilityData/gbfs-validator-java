/*
 *
 *
 *  * Licensed under the EUPL, Version 1.2 or – as soon they will be approved by
 *  * the European Commission - subsequent versions of the EUPL (the "Licence");
 *  * You may not use this work except in compliance with the Licence.
 *  * You may obtain a copy of the Licence at:
 *  *
 *  *   https://joinup.ec.europa.eu/software/page/eupl
 *  *
 *  * Unless required by applicable law or agreed to in writing, software
 *  * distributed under the Licence is distributed on an "AS IS" basis,
 *  * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  * See the Licence for the specific language governing permissions and
 *  * limitations under the Licence.
 *
 */

package org.mobilitydata.gbfs.validation.validator;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.everit.json.schema.ValidationException;
import org.json.JSONObject;
import org.mobilitydata.gbfs.validation.model.FileValidationError;
import org.mobilitydata.gbfs.validation.model.FileValidationResult;
import org.mobilitydata.gbfs.validation.validator.versions.Version;
import org.mobilitydata.gbfs.validation.validator.versions.VersionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class FileValidator {

  private static final Logger logger = LoggerFactory.getLogger(
    FileValidator.class
  );
  private final Version version;
  private static final Map<String, FileValidator> FILE_VALIDATORS =
    new ConcurrentHashMap<>();

  public static FileValidator getFileValidator(String detectedVersion) {
    if (!VersionFactory.isSupportedVersion(detectedVersion)) {
      return new FileValidator(VersionFactory.createVersion(detectedVersion));
    }
    return FILE_VALIDATORS.computeIfAbsent(
      detectedVersion,
      version -> new FileValidator(VersionFactory.createVersion(version))
    );
  }

  protected FileValidator(Version version) {
    this.version = version;
  }

  public FileValidationResult validate(
    String feedName,
    Map<String, JSONObject> feedMap
  ) {
    if (version.getFileNames().contains(feedName)) {
      JSONObject feed = feedMap.get(feedName);
      int errorsCount = 0;
      List<FileValidationError> validationErrors = List.of();

      org.everit.json.schema.Schema schema = version.getSchema(
        feedName,
        feedMap
      );

      try {
        schema.validate(feed);
      } catch (ValidationException validationException) {
        errorsCount = validationException.getViolationCount();
        validationErrors = mapToValidationErrors(validationException);
      }

      return new FileValidationResult(
        feedName,
        isRequired(feedName),
        feed != null,
        errorsCount,
        schema.toString(),
        Optional.ofNullable(feed).map(JSONObject::toString).orElse(null),
        version.getVersionString(),
        version.getSchemaVersion(),
        validationErrors,
        java.util.Collections.emptyList() // Added for systemErrors
      );
    }

    logger.warn(
      "Schema not found for gbfs feed={} version={}",
      feedName,
      version.getVersionString()
    );
    return null;
  }

  List<FileValidationError> mapToValidationErrors(
    ValidationException validationException
  ) {
    if (validationException.getCausingExceptions().isEmpty()) {
      return List.of(
        new FileValidationError(
          validationException.getSchemaLocation(),
          validationException.getPointerToViolation(),
          validationException.getMessage(),
          validationException.getKeyword()
        )
      );
    } else {
      return validationException
        .getCausingExceptions()
        .stream()
        .map(this::mapToValidationErrors)
        .flatMap(List::stream)
        .toList();
    }
  }

  private boolean isRequired(String feedName) {
    return version.isFileRequired(feedName);
  }

  public FileValidationResult validateMissingFile(String file) {
    var isRequired = version.isFileRequired(file);
    return new FileValidationResult(
      file,
      isRequired,
      false,
      isRequired ? 1 : 0,
      version.getSchema(file).toString(),
      null,
      version.getVersionString(),
      version.getSchemaVersion(),
      List.of(),
      java.util.Collections.emptyList()
    );
  }
}
