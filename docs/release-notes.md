# Release notes

## 2027

### Trino Gateway 24 (Planned Date) { id="24" }

Artifacts:

* [JAR file gateway-ha-24-jar-with-dependencies.jar](https://repo1.maven.org/maven2/io/trino/gateway/gateway-ha/24/gateway-ha-24-jar-with-dependencies.jar)
* Container image `trinodb/trino-gateway:24`
* Source code as
  [tar.gz](https://github.com/trinodb/trino-gateway/archive/refs/tags/24.tar.gz)
  or [zip](https://github.com/trinodb/trino-gateway/archive/refs/tags/24.zip)
* [Trino Helm chart](https://trinodb.github.io/charts/) `trino/trino-gateway` version `1.24.0`

Changes:

**General**

* [:warning: Breaking change:](#breaking) Update Jackson from version 2 to
  version 3. Custom [router modules](routers.md#add-router-provider-module)
  that use Jackson classes must change to the classes in the `tools.jackson`
  packages, and must be compiled with Trino Gateway 24.
  ([#1528](https://github.com/trinodb/trino-gateway/pull/1528))

**Security**

* [:warning: Breaking change:](#breaking) Reject POST requests to the
  [API of Trino Gateway](gateway-api.md) and the `/entity` endpoint that
  declare a content type other than `application/json` with HTTP status 415,
  such as requests sent with `curl -d` without a `Content-Type` header. Add
  the `Content-Type: application/json` header to such requests.
  ([#1537](https://github.com/trinodb/trino-gateway/issues/1537))

**UI**

**Helm chart**

More details and a list of all merged pull requests are [available in the
milestone 24
list](https://github.com/trinodb/trino-gateway/pulls?q=is%3Apr+milestone%3A24+is%3Aclosed)
and the [GitHub release section for version
24](https://github.com/trinodb/trino-gateway/releases/tag/24).

## Older releases

The release notes of older releases are on separate pages for each year.

**[2026](release-notes-2026.md)**

* [Trino Gateway 23](release-notes-2026.md#23){ id="23" .moved }, 14 Dec 2026
* [Trino Gateway 22](release-notes-2026.md#22){ id="22" .moved }, 20 Oct 2026
* [Trino Gateway 21](release-notes-2026.md#21){ id="21" .moved }, 25 Aug 2026
* [Trino Gateway 20](release-notes-2026.md#20){ id="20" .moved }, 25 Jun 2026
* [Trino Gateway 19](release-notes-2026.md#19){ id="19" .moved }, 11 May 2026
* [Trino Gateway 18](release-notes-2026.md#18){ id="18" .moved }, 4 Mar 2026
* [Trino Gateway 17](release-notes-2026.md#17){ id="17" .moved }, 31 Jan 2026

**[2025](release-notes-2025.md)**

* [Trino Gateway 16](release-notes-2025.md#16){ id="16" .moved }, 17 Sep 2025
* [Trino Gateway 15](release-notes-2025.md#15){ id="15" .moved }, 12 Mar 2025
* [Trino Gateway 14](release-notes-2025.md#14){ id="14" .moved }, 14 Feb 2025

**[2024](release-notes-2024.md)**

* [Trino Gateway 13](release-notes-2024.md#13){ id="13" .moved }, 3 Dec 2024
* [Trino Gateway 12](release-notes-2024.md#12){ id="12" .moved }, 7 Nov 2024
* [Trino Gateway 11](release-notes-2024.md#11){ id="11" .moved }, 12 Sep 2024
* [Trino Gateway 10](release-notes-2024.md#10){ id="10" .moved }, 24 Jul 2024
* [Trino Gateway 9](release-notes-2024.md#9){ id="9" .moved }, 8 May 2024
* [Trino Gateway 8](release-notes-2024.md#8){ id="8" .moved }, 6 May 2024
* [Trino Gateway 7](release-notes-2024.md#7){ id="7" .moved }, 21 Mar 2024
* [Trino Gateway 6](release-notes-2024.md#6){ id="6" .moved }, 16 Feb 2024
* [Trino Gateway 5](release-notes-2024.md#5){ id="5" .moved }, 24 Jan 2024

**[2023](release-notes-2023.md)**

* [Trino Gateway 4](release-notes-2023.md#4){ id="4" .moved }, 30 Nov 2023
* [Trino Gateway 3](release-notes-2023.md#3){ id="3" .moved }, 26 Sep 2023

## Breaking changes <a name="breaking">

Starting with Trino Gateway 10, release note entries include a [:warning:
Breaking change:](#breaking) prefix to highlight any changes as potentially 
breaking changes. The following changes are considered and may require
adjustments:

* Removal or renaming of configuration properties that may prevent startup or 
  require configuration changes.
* Changes to default values for configuration properties that may significantly
  change the behavior of a system.
* Updates to the requirements for external systems or software used with 
  Trino Gateway.
* Non-backwards compatible changes which may require router modules to 
  be updated.
* Otherwise significant changes that requires specific attention from teams 
  managing a Trino Gateway deployment.
