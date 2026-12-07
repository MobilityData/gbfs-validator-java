package org.mobilitydata.gbfs.validator.api;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.DefaultRedirectStrategy;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.message.BasicHeader;
import org.junit.jupiter.api.Test;

/**
 * Runs on the API's classpath, where the Spring Boot BOM manages HttpClient. Some HttpClient
 * versions refuse same-host redirects on default ports when a sensitive header is set, which would
 * break most authenticated feeds that redirect.
 */
public class RedirectStrategyTest {

  @Test
  void sameHostRedirectOnDefaultPortIsAllowedWithSensitiveHeader() {
    HttpGet redirect = new HttpGet("https://feeds.example.com/gbfs.json");
    redirect.setHeader(new BasicHeader("Authorization", "Bearer token", true));
    assertTrue(
      DefaultRedirectStrategy.INSTANCE.isRedirectAllowed(
        new HttpHost("https", "feeds.example.com", 443),
        new HttpHost("https", "feeds.example.com", -1),
        redirect,
        HttpClientContext.create()
      )
    );
  }
}
