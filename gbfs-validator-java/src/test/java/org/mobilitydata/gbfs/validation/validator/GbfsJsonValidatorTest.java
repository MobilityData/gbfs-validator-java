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

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mobilitydata.gbfs.validation.model.FileValidationError;
import org.mobilitydata.gbfs.validation.model.FileValidationResult;
import org.mobilitydata.gbfs.validation.model.ValidationResult;
import org.mobilitydata.gbfs.validation.model.ValidatorError;

class GbfsJsonValidatorTest {

  @Test
  void testReleaseCandidatesKeepVersionAndValidateOtherFields() {
    assertReleaseCandidateValidation("2.3", "2.3-RC2");
    assertReleaseCandidateValidation("3.1", "3.1-RC3");
    assertReleaseCandidateValidation("3.2-RC", "3.2-RC1");
  }

  @Test
  void testCanonicalResultMatchesLegacyConstructor() {
    FileValidationResult canonical = new GbfsJsonValidator()
      .validate(Map.of("gbfs", getFixture("fixtures/v3.1/gbfs.json")))
      .files()
      .get("gbfs");
    FileValidationResult legacy = new FileValidationResult(
      canonical.file(),
      canonical.required(),
      canonical.exists(),
      canonical.errorsCount(),
      canonical.schema(),
      canonical.fileContents(),
      canonical.version(),
      canonical.errors(),
      canonical.validatorErrors()
    );

    assertEquals("3.1", canonical.validatedVersion());
    assertNull(legacy.validatedVersion());
    assertTrue(canonical.sameAs(legacy));
    assertTrue(legacy.sameAs(canonical));
  }

  private void assertReleaseCandidateValidation(
    String schemaVersion,
    String declaredVersion
  ) {
    JSONObject gbfs = new JSONObject(
      new JSONTokener(getFixture("fixtures/v" + schemaVersion + "/gbfs.json"))
    );
    gbfs.put("version", declaredVersion);
    gbfs.put("ttl", -1);

    ValidationResult result = new GbfsJsonValidator()
      .validate(
        Map.of(
          "gbfs",
          new ByteArrayInputStream(
            gbfs.toString().getBytes(StandardCharsets.UTF_8)
          ),
          "system_information",
          new ByteArrayInputStream("{".getBytes(StandardCharsets.UTF_8))
        )
      );

    FileValidationResult file = result.files().get("gbfs");
    assertEquals(declaredVersion, result.summary().version());
    assertEquals(declaredVersion, file.version());
    assertEquals(schemaVersion, file.validatedVersion());
    assertTrue(file.required());
    FileValidationResult malformed = result.files().get("system_information");
    assertEquals(schemaVersion, malformed.validatedVersion());
    assertNull(malformed.version());
    assertEquals("PARSE_ERROR", malformed.validatorErrors().get(0).error());
    FileValidationResult missing = result.files().get("gbfs_versions");
    assertFalse(missing.exists());
    assertEquals(schemaVersion, missing.validatedVersion());
    assertEquals(
      declaredVersion,
      new JSONObject(file.fileContents()).getString("version")
    );
    assertEquals(1, file.errorsCount());
    assertEquals("#/ttl", file.errors().get(0).violationPath());
  }

  @Test
  void testEmptyDeliveryMapValidation() {
    GbfsJsonValidator validator = new GbfsJsonValidator();
    Map<String, InputStream> deliveryMap = new HashMap<>();
    ValidationResult result = validator.validate(deliveryMap);

    // The expected error count is 2, because there are two required files
    // missing in an empty delivery, gbfs.json, and system_information.json
    Assertions.assertEquals(2, result.summary().errorsCount());
  }

  @Test
  void testSuccessfulV1_0Validation() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put("gbfs", getFixture("fixtures/v1.0/gbfs.json"));
    deliveryMap.put(
      "system_information",
      getFixture("fixtures/v1.0/system_information.json")
    );
    deliveryMap.put(
      "system_hours",
      getFixture("fixtures/v1.0/system_hours.json")
    );

    ValidationResult result = validator.validate(deliveryMap);

    printErrors("1.0", result);

    Assertions.assertEquals("1.0", result.summary().version());
    Assertions.assertEquals(0, result.summary().errorsCount());
  }

  @Test
  void testSuccessfulV1_1Validation() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put("gbfs", getFixture("fixtures/v1.1/gbfs.json"));
    deliveryMap.put(
      "gbfs_versions",
      getFixture("fixtures/v1.1/gbfs_versions.json")
    );
    deliveryMap.put(
      "system_information",
      getFixture("fixtures/v1.1/system_information.json")
    );
    deliveryMap.put(
      "system_hours",
      getFixture("fixtures/v1.1/system_hours.json")
    );

    ValidationResult result = validator.validate(deliveryMap);

    printErrors("1.1", result);

    Assertions.assertEquals("1.1", result.summary().version());
    Assertions.assertEquals(0, result.summary().errorsCount());
  }

  @Test
  void testSuccessfulV2_0Validation() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put("gbfs", getFixture("fixtures/v2.0/gbfs.json"));
    deliveryMap.put(
      "gbfs_versions",
      getFixture("fixtures/v2.0/gbfs_versions.json")
    );
    deliveryMap.put(
      "system_information",
      getFixture("fixtures/v2.0/system_information.json")
    );
    deliveryMap.put(
      "system_hours",
      getFixture("fixtures/v2.0/system_hours.json")
    );

    ValidationResult result = validator.validate(deliveryMap);

    printErrors("2.0", result);

    Assertions.assertEquals("2.0", result.summary().version());
    Assertions.assertEquals(0, result.summary().errorsCount());
  }

  @Test
  void testSuccessfulV2_1Validation() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put("gbfs", getFixture("fixtures/v2.1/gbfs.json"));
    deliveryMap.put(
      "gbfs_versions",
      getFixture("fixtures/v2.1/gbfs_versions.json")
    );
    deliveryMap.put(
      "system_information",
      getFixture("fixtures/v2.1/system_information.json")
    );
    deliveryMap.put(
      "vehicle_types",
      getFixture("fixtures/v2.1/vehicle_types.json")
    );
    deliveryMap.put(
      "station_information",
      getFixture("fixtures/v2.1/station_information.json")
    );
    deliveryMap.put(
      "station_status",
      getFixture("fixtures/v2.1/station_status.json")
    );
    deliveryMap.put(
      "free_bike_status",
      getFixture("fixtures/v2.1/free_bike_status.json")
    );
    deliveryMap.put(
      "system_hours",
      getFixture("fixtures/v2.1/system_hours.json")
    );
    deliveryMap.put(
      "system_calendar",
      getFixture("fixtures/v2.1/system_calendar.json")
    );
    deliveryMap.put(
      "system_regions",
      getFixture("fixtures/v2.1/system_regions.json")
    );
    deliveryMap.put(
      "system_alerts",
      getFixture("fixtures/v2.1/system_alerts.json")
    );
    deliveryMap.put(
      "geofencing_zones",
      getFixture("fixtures/v2.1/geofencing_zones.json")
    );

    ValidationResult result = validator.validate(deliveryMap);

    printErrors("2.1", result);

    Assertions.assertEquals("2.1", result.summary().version());
    Assertions.assertEquals(0, result.summary().errorsCount());
  }

  @Test
  void testSuccessfulV2_2Validation() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put("gbfs", getFixture("fixtures/v2.2/gbfs.json"));
    deliveryMap.put(
      "gbfs_versions",
      getFixture("fixtures/v2.2/gbfs_versions.json")
    );
    deliveryMap.put(
      "system_information",
      getFixture("fixtures/v2.2/system_information.json")
    );
    deliveryMap.put(
      "vehicle_types",
      getFixture("fixtures/v2.2/vehicle_types.json")
    );
    deliveryMap.put(
      "station_information",
      getFixture("fixtures/v2.2/station_information.json")
    );
    deliveryMap.put(
      "station_status",
      getFixture("fixtures/v2.2/station_status.json")
    );
    deliveryMap.put(
      "free_bike_status",
      getFixture("fixtures/v2.2/free_bike_status.json")
    );
    deliveryMap.put(
      "system_hours",
      getFixture("fixtures/v2.2/system_hours.json")
    );
    deliveryMap.put(
      "system_calendar",
      getFixture("fixtures/v2.2/system_calendar.json")
    );
    deliveryMap.put(
      "system_regions",
      getFixture("fixtures/v2.2/system_regions.json")
    );
    deliveryMap.put(
      "system_pricing_plans",
      getFixture("fixtures/v2.2/system_pricing_plans.json")
    );
    deliveryMap.put(
      "system_alerts",
      getFixture("fixtures/v2.2/system_alerts.json")
    );
    deliveryMap.put(
      "geofencing_zones",
      getFixture("fixtures/v2.2/geofencing_zones.json")
    );

    ValidationResult result = validator.validate(deliveryMap);

    printErrors("2.2", result);

    Assertions.assertEquals("2.2", result.summary().version());
    Assertions.assertEquals(0, result.summary().errorsCount());
  }

  @Test
  void testSuccessfulV2_3Validation() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put("gbfs", getFixture("fixtures/v2.3/gbfs.json"));
    deliveryMap.put(
      "gbfs_versions",
      getFixture("fixtures/v2.3/gbfs_versions.json")
    );
    deliveryMap.put(
      "system_information",
      getFixture("fixtures/v2.3/system_information.json")
    );
    deliveryMap.put(
      "vehicle_types",
      getFixture("fixtures/v2.3/vehicle_types.json")
    );
    deliveryMap.put(
      "station_information",
      getFixture("fixtures/v2.3/station_information.json")
    );
    deliveryMap.put(
      "station_status",
      getFixture("fixtures/v2.3/station_status.json")
    );
    deliveryMap.put(
      "free_bike_status",
      getFixture("fixtures/v2.3/free_bike_status.json")
    );
    deliveryMap.put(
      "system_hours",
      getFixture("fixtures/v2.3/system_hours.json")
    );
    deliveryMap.put(
      "system_calendar",
      getFixture("fixtures/v2.3/system_calendar.json")
    );
    deliveryMap.put(
      "system_regions",
      getFixture("fixtures/v2.3/system_regions.json")
    );
    deliveryMap.put(
      "system_pricing_plans",
      getFixture("fixtures/v2.3/system_pricing_plans.json")
    );
    deliveryMap.put(
      "system_alerts",
      getFixture("fixtures/v2.3/system_alerts.json")
    );
    deliveryMap.put(
      "geofencing_zones",
      getFixture("fixtures/v2.3/geofencing_zones.json")
    );

    ValidationResult result = validator.validate(deliveryMap);

    printErrors("2.3", result);

    Assertions.assertEquals("2.3", result.summary().version());
    Assertions.assertEquals(0, result.summary().errorsCount());
  }

  @Test
  void testSuccessfulV3_0Validation() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put("gbfs", getFixture("fixtures/v3.0/gbfs.json"));
    deliveryMap.put(
      "gbfs_versions",
      getFixture("fixtures/v3.0/gbfs_versions.json")
    );
    deliveryMap.put(
      "system_information",
      getFixture("fixtures/v3.0/system_information.json")
    );
    deliveryMap.put(
      "vehicle_types",
      getFixture("fixtures/v3.0/vehicle_types.json")
    );
    deliveryMap.put(
      "station_information",
      getFixture("fixtures/v3.0/station_information.json")
    );
    deliveryMap.put(
      "station_status",
      getFixture("fixtures/v3.0/station_status.json")
    );
    deliveryMap.put(
      "vehicle_status",
      getFixture("fixtures/v3.0/vehicle_status.json")
    );
    deliveryMap.put("manifest", getFixture("fixtures/v3.0/manifest.json"));
    deliveryMap.put(
      "system_regions",
      getFixture("fixtures/v3.0/system_regions.json")
    );
    deliveryMap.put(
      "system_pricing_plans",
      getFixture("fixtures/v3.0/system_pricing_plans.json")
    );
    deliveryMap.put(
      "system_alerts",
      getFixture("fixtures/v3.0/system_alerts.json")
    );
    deliveryMap.put(
      "geofencing_zones",
      getFixture("fixtures/v3.0/geofencing_zones.json")
    );

    ValidationResult result = validator.validate(deliveryMap);

    printErrors("3.0", result);

    Assertions.assertEquals("3.0", result.summary().version());
    Assertions.assertEquals(0, result.summary().errorsCount());
  }

  @Test
  void testSuccessfulV3_1Validation() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put("gbfs", getFixture("fixtures/v3.1/gbfs.json"));
    deliveryMap.put(
      "gbfs_versions",
      getFixture("fixtures/v3.1/gbfs_versions.json")
    );
    deliveryMap.put(
      "system_information",
      getFixture("fixtures/v3.1/system_information.json")
    );
    deliveryMap.put(
      "vehicle_types",
      getFixture("fixtures/v3.1/vehicle_types.json")
    );
    deliveryMap.put(
      "station_information",
      getFixture("fixtures/v3.1/station_information.json")
    );
    deliveryMap.put(
      "station_status",
      getFixture("fixtures/v3.1/station_status.json")
    );
    deliveryMap.put(
      "vehicle_status",
      getFixture("fixtures/v3.1/vehicle_status.json")
    );
    deliveryMap.put("manifest", getFixture("fixtures/v3.1/manifest.json"));
    deliveryMap.put(
      "system_regions",
      getFixture("fixtures/v3.1/system_regions.json")
    );
    deliveryMap.put(
      "system_pricing_plans",
      getFixture("fixtures/v3.1/system_pricing_plans.json")
    );
    deliveryMap.put(
      "system_alerts",
      getFixture("fixtures/v3.1/system_alerts.json")
    );
    deliveryMap.put(
      "geofencing_zones",
      getFixture("fixtures/v3.1/geofencing_zones.json")
    );
    deliveryMap.put(
      "vehicle_availability",
      getFixture("fixtures/v3.1/vehicle_availability.json")
    );

    ValidationResult result = validator.validate(deliveryMap);

    printErrors("3.1", result);

    Assertions.assertEquals("3.1", result.summary().version());
    Assertions.assertEquals(0, result.summary().errorsCount());
    Assertions.assertTrue(result.files().get("manifest").exists());
    Assertions.assertEquals(0, result.files().get("manifest").errorsCount());
    Assertions.assertTrue(result.files().get("vehicle_availability").exists());
    Assertions.assertEquals(
      0,
      result.files().get("vehicle_availability").errorsCount()
    );
  }

  @Test
  void testSuccessfulV3_2RCValidation() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put("gbfs", getFixture("fixtures/v3.2-RC/gbfs.json"));
    deliveryMap.put(
      "gbfs_versions",
      getFixture("fixtures/v3.2-RC/gbfs_versions.json")
    );
    deliveryMap.put(
      "system_information",
      getFixture("fixtures/v3.2-RC/system_information.json")
    );
    deliveryMap.put(
      "vehicle_types",
      getFixture("fixtures/v3.2-RC/vehicle_types.json")
    );
    deliveryMap.put(
      "station_information",
      getFixture("fixtures/v3.2-RC/station_information.json")
    );
    deliveryMap.put(
      "station_status",
      getFixture("fixtures/v3.2-RC/station_status.json")
    );
    deliveryMap.put(
      "vehicle_status",
      getFixture("fixtures/v3.2-RC/vehicle_status.json")
    );
    deliveryMap.put("manifest", getFixture("fixtures/v3.2-RC/manifest.json"));
    deliveryMap.put(
      "system_regions",
      getFixture("fixtures/v3.2-RC/system_regions.json")
    );
    deliveryMap.put(
      "system_pricing_plans",
      getFixture("fixtures/v3.2-RC/system_pricing_plans.json")
    );
    deliveryMap.put(
      "system_alerts",
      getFixture("fixtures/v3.2-RC/system_alerts.json")
    );
    deliveryMap.put(
      "geofencing_zones",
      getFixture("fixtures/v3.2-RC/geofencing_zones.json")
    );
    deliveryMap.put(
      "vehicle_availability",
      getFixture("fixtures/v3.2-RC/vehicle_availability.json")
    );

    ValidationResult result = validator.validate(deliveryMap);

    printErrors("3.2-RC", result);

    Assertions.assertEquals("3.2-RC", result.summary().version());
    Assertions.assertEquals(0, result.summary().errorsCount());
    Assertions.assertTrue(result.files().get("manifest").exists());
    Assertions.assertEquals(0, result.files().get("manifest").errorsCount());
    Assertions.assertTrue(result.files().get("vehicle_availability").exists());
    Assertions.assertEquals(
      0,
      result.files().get("vehicle_availability").errorsCount()
    );
  }

  @Test
  void testFailed2_3Validation() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    InputStream freeBikeStatus = getFixture(
      "fixtures/v2.3/free_bike_status_with_error.json"
    );
    FileValidationResult result = validator.validateFile(
      "free_bike_status",
      freeBikeStatus
    );

    Assertions.assertEquals("2.3", result.version());
    Assertions.assertEquals(6, result.errorsCount());
  }

  @Test
  void testMissingDefaultPricingPlanIdWithPricingPlans() {
    FileValidationResult result = validateVehicleTypesWithoutDefaultPricingPlan(
      "3.0",
      true
    );

    Assertions.assertEquals("3.0", result.version());
    Assertions.assertEquals(1, result.errorsCount());
    FileValidationError error = result.errors().get(0);
    Assertions.assertEquals("required", error.keyword());
    Assertions.assertEquals("#/data/vehicle_types/0", error.violationPath());
    Assertions.assertTrue(error.message().contains("default_pricing_plan_id"));
  }

  @Test
  void testMissingDefaultPricingPlanIdWithoutPricingPlans() {
    FileValidationResult result = validateVehicleTypesWithoutDefaultPricingPlan(
      "3.0",
      false
    );

    Assertions.assertEquals("3.0", result.version());
    Assertions.assertEquals(0, result.errorsCount());
  }

  @Test
  void testDefaultPricingPlanIdIsOptionalInV2_3() {
    FileValidationResult result = validateVehicleTypesWithoutDefaultPricingPlan(
      "2.3",
      true
    );

    Assertions.assertEquals("2.3", result.version());
    Assertions.assertEquals(0, result.errorsCount());
  }

  /**
   * Validates a vehicle_types file with a single vehicle type that has no pricing plan fields.
   */
  private FileValidationResult validateVehicleTypesWithoutDefaultPricingPlan(
    String version,
    boolean withPricingPlans
  ) {
    String fixtures = "fixtures/v" + version + "/";
    JSONObject vehicleTypes = new JSONObject(
      new JSONTokener(getFixture(fixtures + "vehicle_types.json"))
    );
    JSONObject data = vehicleTypes.getJSONObject("data");
    JSONObject vehicleType = data
      .getJSONArray("vehicle_types")
      .getJSONObject(0);
    vehicleType.remove("default_pricing_plan_id");
    vehicleType.remove("pricing_plan_ids");
    data.put("vehicle_types", List.of(vehicleType));

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put("gbfs", getFixture(fixtures + "gbfs.json"));
    deliveryMap.put(
      "vehicle_types",
      new ByteArrayInputStream(
        vehicleTypes.toString().getBytes(StandardCharsets.UTF_8)
      )
    );
    if (withPricingPlans) {
      deliveryMap.put(
        "system_pricing_plans",
        getFixture(fixtures + "system_pricing_plans.json")
      );
    }

    return new GbfsJsonValidator()
      .validate(deliveryMap)
      .files()
      .get("vehicle_types");
  }

  @Test
  void testMalformedVehicleAvailabilityReturnsParseError() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    FileValidationResult result = validator.validateFile(
      "vehicle_availability",
      new ByteArrayInputStream("{".getBytes(StandardCharsets.UTF_8))
    );

    Assertions.assertFalse(result.validatorErrors().isEmpty());
    Assertions.assertEquals(
      "PARSE_ERROR",
      result.validatorErrors().get(0).error()
    );
    Assertions.assertNotNull(result.schema());
  }

  @Test
  void testDuplicateKeyInOneFileStillValidatesOtherFiles() {
    GbfsJsonValidator validator = new GbfsJsonValidator();
    String systemInformation =
      """
      {
        "last_updated": "2024-03-21T09:25:53.343Z",
        "ttl": 1800,
        "version": "3.0",
        "data": {
          "rental_apps": {
            "android": { "store_uri": "https://a.example.com" },
            "android": { "store_uri": "https://b.example.com" }
          }
        }
      }
      """;

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put("gbfs", getFixture("fixtures/v3.0/gbfs.json"));
    deliveryMap.put(
      "system_information",
      new ByteArrayInputStream(
        systemInformation.getBytes(StandardCharsets.UTF_8)
      )
    );
    deliveryMap.put(
      "gbfs_versions",
      getFixture("fixtures/v3.0/gbfs_versions.json")
    );

    ValidationResult result = validator.validate(deliveryMap);

    Assertions.assertEquals("3.0", result.summary().version());
    FileValidationResult systemInfoResult = result
      .files()
      .get("system_information");
    Assertions.assertTrue(systemInfoResult.exists());
    Assertions.assertNotNull(systemInfoResult.schema());
    Assertions.assertEquals(1, systemInfoResult.validatorErrors().size());
    Assertions.assertEquals(
      "PARSE_ERROR",
      systemInfoResult.validatorErrors().get(0).error()
    );
    Assertions.assertTrue(
      systemInfoResult
        .validatorErrors()
        .get(0)
        .message()
        .contains("Duplicate key \"android\"")
    );
    Assertions.assertEquals(0, result.files().get("gbfs").errorsCount());
    Assertions.assertEquals(
      0,
      result.files().get("gbfs_versions").errorsCount()
    );
  }

  @Test
  void testTruncatedFileInDeliveryReturnsParseError() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put("gbfs", getFixture("fixtures/v2.2/gbfs.json"));
    deliveryMap.put(
      "system_information",
      new ByteArrayInputStream("{\"data\": {".getBytes(StandardCharsets.UTF_8))
    );

    ValidationResult result = validator.validate(deliveryMap);

    FileValidationResult systemInfoResult = result
      .files()
      .get("system_information");
    Assertions.assertTrue(systemInfoResult.exists());
    Assertions.assertEquals(
      "PARSE_ERROR",
      systemInfoResult.validatorErrors().get(0).error()
    );
    Assertions.assertEquals(0, result.files().get("gbfs").errorsCount());
  }

  @Test
  void testMissingRequiredFile() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put("gbfs", getFixture("fixtures/v2.2/gbfs.json"));

    ValidationResult result = validator.validate(deliveryMap);

    Assertions.assertTrue(result.files().get("system_information").required());
    Assertions.assertFalse(result.files().get("system_information").exists());

    Assertions.assertEquals(1, result.summary().errorsCount());
  }

  @Test
  void testMissingDiscoveryFileAsOf20() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put(
      "system_hours",
      getFixture("fixtures/v2.0/system_hours.json")
    );

    ValidationResult result = validator.validate(deliveryMap);

    Assertions.assertTrue(result.files().get("gbfs").required());
    Assertions.assertFalse(result.files().get("gbfs").exists());
  }

  @Test
  void testMissingNotRequiredFile() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put("gbfs", getFixture("fixtures/v2.2/gbfs.json"));
    deliveryMap.put(
      "system_information",
      getFixture("fixtures/v2.2/system_information.json")
    );

    ValidationResult result = validator.validate(deliveryMap);

    Assertions.assertFalse(result.files().get("vehicle_types").required());
    Assertions.assertFalse(result.files().get("vehicle_types").exists());

    Assertions.assertEquals(0, result.summary().errorsCount());
  }

  @Test
  void testSystemInformationTimeZones() {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    Map<String, InputStream> deliveryMap = new HashMap<>();
    deliveryMap.put(
      "gbfs",
      getFixture("fixtures/v2.2/system_information.json")
    );

    ValidationResult result = validator.validate(deliveryMap);
  }

  private InputStream getFixture(String name) {
    InputStream inputStream = getClass()
      .getClassLoader()
      .getResourceAsStream(name);
    return inputStream;
  }

  private void printErrors(String version, ValidationResult result) {
    result
      .files()
      .entrySet()
      .stream()
      .filter(entry -> entry.getValue() != null)
      .filter(entry -> entry.getValue().errorsCount() > 0)
      .forEach(entry -> {
        System.out.println("Version " + version + " - File: " + entry.getKey());
        entry.getValue().errors().forEach(System.out::println);
      });
  }

  @Test
  void testParseError() {
    GbfsJsonValidator validator = new GbfsJsonValidator();
    String invalidJson =
      "{ \"name\": \"test_feed_parse_error.json\", \"data\": {";
    InputStream inputStream = new ByteArrayInputStream(
      invalidJson.getBytes(StandardCharsets.UTF_8)
    );

    FileValidationResult result = validator.validateFile("gbfs", inputStream);

    assertNotNull(result, "FileValidationResult should not be null.");
    assertTrue(
      result.errors().isEmpty(),
      "Validation errors should be empty for a parse error."
    );
    assertFalse(
      result.validatorErrors().isEmpty(),
      "System errors should be present for a parse error."
    );

    assertEquals(
      1,
      result.validatorErrors().size(),
      "There should be one system error."
    );
    ValidatorError validatorError = result.validatorErrors().get(0);
    assertEquals(
      "PARSE_ERROR",
      validatorError.error(),
      "System error code should be PARSE_ERROR."
    );
    assertTrue(
      validatorError
        .message()
        .contains(
          "A JSONObject text must end with '}' at 49 [character 50 line 1]"
        ),
      "System error message should indicate unterminated object."
    );
    assertEquals(invalidJson, result.fileContents());
  }

  @Test
  void testReadError() throws IOException {
    GbfsJsonValidator validator = new GbfsJsonValidator();

    // Create a throwing input stream that will cause a read error
    InputStream throwingInputStream = new ThrowingInputStream();

    FileValidationResult result = validator.validateFile(
      "gbfs",
      throwingInputStream
    );

    assertNotNull(result, "FileValidationResult should not be null.");
    assertTrue(
      result.errors().isEmpty(),
      "Validation errors should be empty for a read error."
    );
    assertNull(
      result.fileContents(),
      "File contents should be null for a read error."
    );

    assertEquals(
      1,
      result.validatorErrors().size(),
      "There should be one system error."
    );
    ValidatorError validatorError = result.validatorErrors().get(0);
    assertEquals(
      "READ_ERROR",
      validatorError.error(),
      "System error code should be READ_ERROR."
    );
    assertTrue(
      validatorError.message().contains("IOException reading stream"),
      "System error message should indicate read error: " +
      validatorError.message()
    );
  }

  // Helper class for testing IOException during read
  private static class ThrowingInputStream extends InputStream {

    @Override
    public int read() throws IOException {
      throw new IOException("Simulated read error");
    }
  }
}
