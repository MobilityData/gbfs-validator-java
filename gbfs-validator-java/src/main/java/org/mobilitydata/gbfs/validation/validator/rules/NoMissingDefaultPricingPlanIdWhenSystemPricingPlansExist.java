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

package org.mobilitydata.gbfs.validation.validator.rules;

import com.jayway.jsonpath.DocumentContext;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * It is required to define default_pricing_plan_id for all vehicle types when the system_pricing_plans file exists
 */
public class NoMissingDefaultPricingPlanIdWhenSystemPricingPlansExist
  implements CustomRuleSchemaPatcher {

  public static final String VEHICLE_TYPE_ITEMS_REQUIRED_SCHEMA_PATH =
    "$.properties.data.properties.vehicle_types.items.required";

  /**
   * Adds default_pricing_plan_id to list of required properties on vehicle types in vehicle_types
   */
  @Override
  public DocumentContext addRule(
    DocumentContext rawSchemaDocumentContext,
    Map<String, JSONObject> feeds
  ) {
    JSONObject pricingPlansFeed = feeds.get("system_pricing_plans");
    JSONArray vehicleTypeItemsRequiredSchema = rawSchemaDocumentContext.read(
      VEHICLE_TYPE_ITEMS_REQUIRED_SCHEMA_PATH
    );
    if (pricingPlansFeed != null) {
      vehicleTypeItemsRequiredSchema.put("default_pricing_plan_id");
    }
    return rawSchemaDocumentContext.set(
      VEHICLE_TYPE_ITEMS_REQUIRED_SCHEMA_PATH,
      vehicleTypeItemsRequiredSchema
    );
  }
}
