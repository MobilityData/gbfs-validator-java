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

package org.mobilitydata.gbfs.validation.validator.versions;

import java.io.InputStream;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.everit.json.schema.Schema;
import org.everit.json.schema.ValidationException;
import org.everit.json.schema.loader.SchemaLoader;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.mobilitydata.gbfs.validation.validator.FileValidator;
import org.mobilitydata.gbfs.validation.validator.SchemaJsonPath;
import org.mobilitydata.gbfs.validation.validator.URIFormatValidator;
import org.mobilitydata.gbfs.validation.validator.rules.CustomRuleSchemaPatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public abstract class AbstractVersion implements Version {

  private static final Logger logger = LoggerFactory.getLogger(
    AbstractVersion.class
  );
  private final String versionString;
  private final String schemaVersion;
  private final List<String> feeds;
  private final Map<String, JSONObject> schemas = new ConcurrentHashMap<>();
  private final Map<String, List<CustomRuleSchemaPatcher>> customRules;

  protected AbstractVersion(
    String versionString,
    List<String> feeds,
    Map<String, List<CustomRuleSchemaPatcher>> customRules
  ) {
    this.versionString = versionString;
    this.schemaVersion = versionString;
    this.feeds = feeds;
    this.customRules = customRules;
  }

  AbstractVersion(String versionString, AbstractVersion canonical) {
    this.versionString = versionString;
    this.schemaVersion = canonical.schemaVersion;
    this.feeds = canonical.feeds;
    this.customRules = canonical.customRules;
  }

  protected AbstractVersion(String versionString, List<String> feeds) {
    this(versionString, feeds, Map.of());
  }

  @Override
  public String getVersionString() {
    return versionString;
  }

  @Override
  public String getSchemaVersion() {
    return schemaVersion;
  }

  @Override
  public List<String> getFileNames() {
    return feeds;
  }

  @Override
  public boolean isFileRequired(String file) {
    return "system_information".equals(file);
  }

  @Override
  public void validate(String fileName, Map<String, JSONObject> feedMap)
    throws ValidationException {
    getSchema(fileName, feedMap).validate(feedMap.get(fileName));
  }

  public Schema getSchema(String feedName, Map<String, JSONObject> feedMap) {
    return loadSchema(
      applyCustomRules(feedName, getRawSchema(feedName), feedMap)
    );
  }

  public Schema getSchema(String feedName) {
    return loadSchema(getRawSchema(feedName));
  }

  private JSONObject getRawSchema(String feedName) {
    return schemas.computeIfAbsent(feedName, this::loadRawSchema);
  }

  private JSONObject applyCustomRules(
    String feedName,
    JSONObject rawSchema,
    Map<String, JSONObject> feedMap
  ) {
    // Risky use of reduce?
    return getCustomRules(feedName)
      .stream()
      .reduce(
        rawSchema,
        (schema, patcher) -> applyRule(schema, patcher, feedMap),
        (a, b) -> a
      );
  }

  private List<CustomRuleSchemaPatcher> getCustomRules(String fileName) {
    return Optional
      .ofNullable(customRules.get(fileName))
      .orElse(Collections.emptyList());
  }

  private JSONObject applyRule(
    JSONObject schema,
    CustomRuleSchemaPatcher patcher,
    Map<String, JSONObject> feedMap
  ) {
    // Must make a copy of the schema, otherwise it will be mutated by json-path
    return patcher
      .addRule(SchemaJsonPath.parse(new JSONObject(schema.toMap())), feedMap)
      .json();
  }

  private JSONObject loadRawSchema(String feedName) {
    InputStream inputStream =
      FileValidator.class.getClassLoader()
        .getResourceAsStream(
          "schema/v" + schemaVersion + "/" + feedName + ".json"
        );

    if (inputStream == null) {
      logger.warn(
        "Unable to load schema version={} feedName={}",
        schemaVersion,
        feedName
      );
      return null;
    }

    JSONObject schema = new JSONObject(new JSONTokener(inputStream));
    if (!versionString.equals(schemaVersion)) {
      JSONObject versionProperty = schema
        .getJSONObject("properties")
        .optJSONObject("version");
      if (
        versionProperty != null &&
        schemaVersion.equals(versionProperty.optString("const"))
      ) {
        versionProperty.put("const", versionString);
      }
    }
    return schema;
  }

  private org.everit.json.schema.Schema loadSchema(JSONObject rawSchema) {
    SchemaLoader schemaLoader = SchemaLoader
      .builder()
      .enableOverrideOfBuiltInFormatValidators()
      .addFormatValidator(new URIFormatValidator())
      .schemaJson(rawSchema)
      .build();

    return schemaLoader.load().build();
  }
}
