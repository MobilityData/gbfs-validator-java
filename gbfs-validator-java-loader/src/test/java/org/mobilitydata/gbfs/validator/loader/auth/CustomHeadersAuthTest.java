package org.mobilitydata.gbfs.validator.loader.auth;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CustomHeadersAuthTest {

  @Test
  void keepsHeadersInOrder() {
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("X-Api-Key", "key");
    headers.put("Authorization", "Token abc");
    headers.put("X-Empty", "");

    CustomHeadersAuth auth = new CustomHeadersAuth(headers);

    assertEquals(
      List.of("X-Api-Key", "Authorization", "X-Empty"),
      List.copyOf(auth.getHeaders().keySet())
    );
    assertThrows(
      UnsupportedOperationException.class,
      () -> auth.getHeaders().put("X-Other", "value")
    );
  }

  @Test
  void rejectsNoHeaders() {
    assertThrows(
      IllegalArgumentException.class,
      () -> new CustomHeadersAuth(Collections.emptyMap())
    );
    assertThrows(
      IllegalArgumentException.class,
      () -> new CustomHeadersAuth(null)
    );
  }

  @Test
  void rejectsInvalidNames() {
    for (String name : List.of(
      "",
      "X Api Key",
      "X-Api-Key:",
      "X-Ä",
      "X\r\nInjected",
      "X-API-Key: secret"
    )) {
      IllegalArgumentException e = assertThrows(
        IllegalArgumentException.class,
        () -> new CustomHeadersAuth(Map.of(name, "value")),
        name
      );
      assertEquals("Invalid header name", e.getMessage());
    }
  }

  @Test
  void errorsDoNotRepeatTheHeaderName() {
    // A key pasted alone into the name is still a valid header name.
    Map<String, String> missingValue = new LinkedHashMap<>();
    missingValue.put("secretkey123", null);
    for (Map<String, String> headers : List.of(
      missingValue,
      Map.of("secretkey123", "a\nb")
    )) {
      IllegalArgumentException e = assertThrows(
        IllegalArgumentException.class,
        () -> new CustomHeadersAuth(headers)
      );
      assertFalse(e.getMessage().contains("secretkey123"), e.getMessage());
    }
  }

  @Test
  void rejectsHeadersManagedByTheHttpClient() {
    for (String name : List.of(
      "Host",
      "content-length",
      "Transfer-Encoding",
      "Connection"
    )) {
      IllegalArgumentException e = assertThrows(
        IllegalArgumentException.class,
        () -> new CustomHeadersAuth(Map.of(name, "value")),
        name
      );
      assertTrue(e.getMessage().contains(name), e.getMessage());
    }
  }

  @Test
  void rejectsValuesWithLineBreaks() {
    for (String value : List.of("a\r\nX-Injected: b", "a\nb", "a\rb", "a\0b")) {
      assertThrows(
        IllegalArgumentException.class,
        () -> new CustomHeadersAuth(Map.of("X-Api-Key", value)),
        value
      );
    }
  }

  @Test
  void rejectsMissingValue() {
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("X-Api-Key", null);
    assertThrows(
      IllegalArgumentException.class,
      () -> new CustomHeadersAuth(headers)
    );
  }
}
