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

package org.mobilitydata.gbfs.validator.loader.auth;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Authenticates with arbitrary HTTP headers, for example an API key header such as
 * {@code X-API-Key}. The headers are sent with every feed request and, like other credentials,
 * only to the requested origin: a redirect to another origin is not followed.
 */
public class CustomHeadersAuth implements Authentication {

  /** RFC 9110 token characters, the only ones allowed in a header name. */
  private static final Pattern HEADER_NAME = Pattern.compile(
    "[!#$%&'*+\\-.^_`|~0-9A-Za-z]+"
  );

  /** Headers that describe the connection or message framing, which HttpClient manages. */
  private static final Set<String> RESTRICTED_HEADERS = Set.of(
    "host",
    "content-length",
    "transfer-encoding",
    "connection",
    "keep-alive",
    "proxy-connection",
    "upgrade",
    "te",
    "trailer",
    "expect"
  );

  private final Map<String, String> headers;

  /**
   * @param headers header names and values to send, in order; must not be empty
   * @throws IllegalArgumentException if there are no headers, a name is not a valid header name
   *     or is managed by the HTTP client (such as Host), or a value contains a line break
   */
  public CustomHeadersAuth(Map<String, String> headers) {
    if (headers == null || headers.isEmpty()) {
      throw new IllegalArgumentException(
        "Custom headers authentication needs at least one header"
      );
    }
    Map<String, String> copy = new LinkedHashMap<>();
    headers.forEach((name, value) -> {
      validate(name, value);
      copy.put(name, value);
    });
    this.headers = Collections.unmodifiableMap(copy);
  }

  private static void validate(String name, String value) {
    if (name == null || !HEADER_NAME.matcher(name).matches()) {
      // Names are not echoed: a value pasted into the name, such as "X-API-Key: secret", would
      // come back in the error. Only names from the fixed list below are safe to repeat.
      throw new IllegalArgumentException("Invalid header name");
    }
    if (RESTRICTED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
      throw new IllegalArgumentException("Header not allowed: " + name);
    }
    if (value == null) {
      throw new IllegalArgumentException("Missing header value");
    }
    if (
      value.indexOf('\r') >= 0 ||
      value.indexOf('\n') >= 0 ||
      value.indexOf('\0') >= 0
    ) {
      throw new IllegalArgumentException(
        "Header value must not contain line breaks"
      );
    }
  }

  /** @return the headers to send, in the order they were given */
  public Map<String, String> getHeaders() {
    return headers;
  }
}
