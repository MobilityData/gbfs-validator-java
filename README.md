![Build](https://github.com/entur/gbfs-validator-java/actions/workflows/build.yml/badge.svg?branch=master)
![Deploy Maven Central](https://github.com/entur/gbfs-validator-java/actions/workflows/deploy.yml/badge.svg)
[![codecov](https://codecov.io/gh/entur/gbfs-validator-java/graph/badge.svg?token=WP0DSLPSVR)](https://codecov.io/gh/entur/gbfs-validator-java)

# gbfs-validator-java

Validate GBFS feeds. Intended as Java native alternative to https://github.com/MobilityData/gbfs-validator.

Uses the official json schema to validate files.

Maven library available at https://central.sonatype.com/artifact/org.mobilitydata/gbfs-validator-java.

## Example

See the [`example/`](example/) directory for a working Maven project that depends on this library as a published artifact.

## Usage

Create an instance of `GbfsValidator`:

    GbfsValidator gbfsValidator = GbfsValidatorFactory.getGbfsJsonValidator();

The `GbfsValidator` interface has two methods:

### Validate a set of GBFS Files

Validate a set of GBFS files by providing a map of InputStreams, keyed by filename. 
The input streams maybe come from an HTTP response or from files. This validation
method will apply custom rules (see below), by dynamically patching the static JSON
schemas using data from the files themselves.

    gbfsValidator.validate(
      Map.of(
        "gbfs", gbfsInputStream,
        "system_information", systemInformationInputStream
        ...
      )
    );


### Validate a single GBFS file

Validate a single GBFS file by providing a filename and an InputStream. This validation
method will not apply any custom rules, but will validate only using the static JSON
schemas.


    gbfsValidator.validate(
      "system_information", systemInformationInputStream
    ); 

### Using the validation results

The validation methods above will return the `ValidationResult` record. This will contain a summary of the
validation process, as well as a map of validation results per file. See javadocs in `model` for details.


## Additional validation rules

The interface `CustomRuleSchemaPatcher` enables adding additional rules dynamically by schema patching:

    JSONObject addRule(JSONObject rawSchema, Map<String, JSONObject> feeds);

The raw schema along with a map of the data feeds is passed to this method. The patched schema should be returned.

List of additional rules:

* `NoInvalidReferenceToPricingPlansInVehicleStatus`
* `NoInvalidReferenceToPricingPlansInVehicleTypes`
* `NoInvalidReferenceToRegionInStationInformation`
* `NoInvalidReferenceToStation`
* `NoInvalidReferenceToVehicleTypesInStationStatus`
* `NoMissingDefaultPricingPlanIdWhenSystemPricingPlansExist`
* `NoMissingVehicleTypesAvailableWhenVehicleTypesExists`
* `NoMissingOrInvalidVehicleTypeIdInVehicleStatusWhenVehicleTypesExist`
* `NoMissingCurrentRangeMetersInVehicleStatusForMotorizedVehicles`
* `NoMissingStoreUriInSystemInformation`

## HTTP API

The `gbfs-validator-java-api` module runs the validator as an HTTP service. Its contract is defined in [`openapi.yaml`](gbfs-validator-java-api/src/main/resources/public/openapi.yaml), which the server code is generated from.

The API reference for MobilityData's hosted instance is published at https://mobilitydata.github.io/gbfs-validator-java/. The [API docs workflow](.github/workflows/api-docs.yml) builds it from `openapi.yaml` and [`docs/api/openapi-overlay.yaml`](docs/api/openapi-overlay.yaml), which adds the hosted servers, terms of service and contact, each time either file changes on `master`.

### Authentication

Protected feeds can be loaded with credentials in the `auth` object of the request. `authType` selects the kind:

| `authType` | Fields |
| --- | --- |
| `basicAuth` | `username`, `password` |
| `bearerToken` | `token` |
| `oauthClientCredentialsGrant` | `clientId`, `clientSecret`, `tokenUrl` |
| `customHeaders` | `headers`: a list of `{ "key": ..., "value": ... }` |

Custom headers are for credentials, such as an API key header a feed expects. They are treated as secrets, like the other auth types, so they are only sent to the requested origin (see [Redirects and credentials](#redirects-and-credentials)):

    {
      "feedUrl": "https://example.com/gbfs.json",
      "auth": {
        "authType": "customHeaders",
        "headers": [{ "key": "X-API-Key", "value": "THE_API_KEY" }]
      }
    }

Entries whose key is empty are skipped, but at least one header must remain. A header name that is not valid, a value with a line break, or a header the HTTP client manages itself (such as `Host` or `Content-Length`) is rejected with status 400.

An `auth` object with a missing or unsupported `authType`, or without the fields its type needs, is rejected with status 400 rather than ignored. The response body gives the reason in `message`, for example `{"status": 400, "error": "Bad Request", "message": "Unsupported auth.authType: bearerTokne. Expected one of [...]"}`.

With the CLI, pass `--auth-type HEADERS` and one `-H "Name: value"` (or `--header`) per header:

    java -jar gbfs-validator-cli.jar -u https://example.com/gbfs.json --auth-type HEADERS -H "X-API-Key: THE_API_KEY"

As a library, pass a `CustomHeadersAuth` to `Loader.load`.

### Private networks and local files

By default the API only loads feeds from public internet addresses. It refuses any URL that resolves to a loopback, private, link-local or other non-public address, including URLs listed in the discovery file, OAuth token URLs and redirect targets. It also refuses `file:` URLs. Refused files are reported as `CONNECTION_ERROR` or `UNSUPPORTED_SCHEME` system errors.

To validate feeds on a private network or local files, for example when running the API on your machine, set:

    loader.public-network-only=false

or the environment variable `LOADER_PUBLICNETWORKONLY=false`. Keep it on for any deployment that untrusted callers can reach.

The CLI and the `Loader` class used as a library are not affected: `new Loader()` still loads any URL or local file.

### Redirects and credentials

Feed credentials (basic, bearer, OAuth or custom headers given in `auth`) are only sent to the requested host and port. A redirect to another host or port is not followed for such requests and is reported as a `REDIRECT_BLOCKED` system error naming both origins. Use the final URL as the feed URL instead.

Custom headers configured on the server (`loader.http.headers`) are sent with every request, to any URL a caller supplies, so do not put secrets in them. When the `Loader` class is used as a library without `publicNetworkOnly`, custom headers are treated like credentials.

## Releasing

The recommended way to release is via the repository's [Releases](https://github.com/MobilityData/gbfs-validator-java/releases) page. 
Publishing from there with tag `vX.Y.Z` triggers `release.yml`, which sets the version from the tag, signs and deploys the artifacts to Maven Central, and attaches the CLI jar to the release. 
The project version is derived from that tag, so no version is ever edited in a pom.

Every push to `master` already publishes `X.Y.Z-SNAPSHOT` to Maven Central, to let developers have the most recent code.
Cut a release only when you want the changes to make their way to the user.

### Picking up a new schema version

To pick up a new [gbfs-json-schema](https://github.com/MobilityData/gbfs-json-schema) release, point this property in `gbfs-validator-java/pom.xml` at the new tag and merge to `master`:

    <gbfsGithubUrl>https://github.com/MobilityData/gbfs-json-schema/archive/refs/tags/v4.3.0.zip</gbfsGithubUrl>

