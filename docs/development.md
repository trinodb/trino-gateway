# Development

## Build requirements

* Mac OS X or Linux
* Java 25+, 64-bit
* Docker

#### Running Trino Gateway in your IDE

The best way to run Trino Gateway for development is to run the
`TrinoGatewayRunner` class.
You need to run `io.trino.gateway.TrinoGatewayRunner.main()` method on your IDE
or execute the following command:

```shell
./mvnw test-compile exec:java -pl gateway-ha -Dexec.classpathScope=test -Dexec.mainClass="io.trino.gateway.TrinoGatewayRunner"
```

The command uses the web UI from the `webapp` module in your local Maven
repository. Build that module first, as described in the [web UI](#web-ui)
section.

#### Running Trino Gateway with HTTPS and authentication

`TrinoGatewayRunner` serves plain HTTP without authentication. To work on
anything that requires TLS, such as the login page, form authentication, or
the authorization roles, run the `TrinoGatewaySecureRunner` class instead:

```shell
./mvnw test-compile exec:java -pl gateway-ha -Dexec.classpathScope=test -Dexec.mainClass="io.trino.gateway.TrinoGatewaySecureRunner"
```

It reads the configuration file `config-secure.yaml` in the `gateway-ha`
folder, and starts the same Trino backends, databases, and tracing collector
as `TrinoGatewayRunner`. The differences are:

* HTTPS on port 8443, with HTTP switched off.
* Form authentication with two preset users.
* The routing rules engine and the request analyzer are switched on. The
  Trino cluster `trino-1` is in the `adhoc` routing group and `trino-2` in the
  `etl` group, so a query with the `X-Trino-Source: airflow` header shows the
  example routing rules sending it to `trino-2`.

The web UI is available at `https://localhost:8443/trino-gateway`. Sign in
with one of the preset users:

| User | Password | Privileges |
| --- | --- | --- |
| `admin` | `admin-Passw0rd` | `ADMIN`, `USER`, and `API` |
| `user` | `user-Passw0rd` | `USER` |

On first use, the runner generates a self-signed certificate, an RSA key pair
for signing the session tokens, and a copy of the example routing rules in
`gateway-ha/target/secure-runner`. Delete that folder to generate them again.
The certificate is valid for one year, and the runner generates a new one when
it has expired. Export the new certificate again for command line clients.
No key material is stored in the repository, and the passwords in
`config-secure.yaml` are intended for local development only.

Browsers warn about the self-signed certificate. Command line clients need
the certificate, which you can export from the generated keystore:

```shell
openssl pkcs12 -in gateway-ha/target/secure-runner/keystore.p12 \
  -passin pass:changeit -nokeys -clcerts | openssl x509 > gateway.crt
curl --cacert gateway.crt https://localhost:8443/trino-gateway
```

The certificate also covers `host.docker.internal`, so a client running in a
container can verify it.

### Build and run

#### Locally

This project requires Java 25. Higher version of Java are verified in our CI
pipeline, but may run into unexpected issues.

Run `./mvnw clean install` to build `trino-gateway`. VM options required for
compilation and testing are specified in `.mvn/jvm.config`.

Edit the configuration file `config.yaml` in the `gateway-ha` folder
and update the database connection details.

Note that tests using Oracle are disabled by default on non-x86_64 CPU architectures.
To enable them, set the environment variable `TG_RUN_ORACLE_TESTS=true`. These tests
will always be run in GitHub CI.

```shell
cd gateway-ha/target/
java -jar gateway-ha-{{VERSION}}-jar-with-dependencies.jar ../config.yaml
```

#### In Docker

Follow the separate [instructions for building the container and running Trino
Gateway with Docker Compose](docker.md).

### Web UI

The web UI is a React application in the `webapp` folder. The folder is also
the `webapp` Maven module, so you can build it with Maven or with the native
tools.

#### Build with Maven

The Maven build needs no local Node.js installation. It installs the required
versions of Node.js and pnpm into `webapp/target/node`, builds the production
bundle into `webapp/target/classes/static`, and packages it as a JAR. The
`gateway-ha` module depends on that JAR and serves the web UI from it.

Build everything from the root of the repository:

```shell
./mvnw clean install
```

Build only the web UI:

```shell
./mvnw install -pl webapp
```

The build also runs the type check and lint. Add `-DskipTests` to skip them.

A build of only the `gateway-ha` module with `-pl gateway-ha` uses the web UI
from your local Maven repository. Build the `webapp` module first, and again
after any change to the web UI, or add `-am` to build both modules.

#### Build with pnpm

Use [pnpm](https://pnpm.io/) in the `webapp` folder for work on the web UI
itself. To use the Node.js and pnpm versions from the Maven build without a
separate installation, add them to the path:

```shell
cd webapp
export PATH="$PWD/target/node:$PATH"
```

Install the dependencies, run the type check and lint, and build the bundle:

```shell
pnpm install
pnpm run check
pnpm run build
```

#### Run the development server

The development server reloads the web UI in the browser on every change. It
forwards all requests for the API to a Trino Gateway on
`http://localhost:8080`, so start Trino Gateway first, for example with the
`TrinoGatewayRunner` class.

```shell
cd webapp
pnpm run dev
```

Open the web UI at `http://localhost:5173/trino-gateway/`. Change the address
of Trino Gateway with `VITE_BASE_URL` in the `webapp/.env.development` file.

#### Test

The functional tests use [Playwright](https://playwright.dev/) and run against
the production bundle with a mocked backend, so they need no running Trino
Gateway:

```shell
cd webapp
pnpm exec playwright install chromium
pnpm run test
```

## Contact, help, and issues

You can contact the Trino Gateway users and contributors on
[Trino slack](https://trino.io/slack) in the `#trino-gateway` and
`#trino-gateway-dev` channels. Use these channels for questions and discussion
about Trino Gateway installation, usage, and development.

If you encounter specific issues or want to propose new features,
[file an issue](https://github.com/trinodb/trino-gateway/issues) and follow the
contribution process for next steps.

## Contributing

Want to help build Trino Gateway? Check out our [contributing
documentation](https://github.com/trinodb/trino-gateway/blob/main/.github/CONTRIBUTING.md)

## Commit messages

Trino Gateway follows the commit message conventions shared across Trino and
airlift, which are based on the [Chris Beams style for git commit
messages](https://cbea.ms/git-commit/). The `check-commit-messages` job in the
CI workflow enforces the conventions on every pull request with the
[check-commit-messages action from
airlift](https://github.com/airlift/github-actions/tree/main/check-commit-messages):

* Subjects must use imperative mood, must not start with a lowercase letter or
  end with a period, and must not exceed 60 characters. Aim for 50 characters.
* Description lines must not exceed 79 characters, and should wrap at 72.
  URLs, trailers, quoted text, fenced code blocks, and other long, unwrappable
  content are exempt.
* `Assisted-by` and `Co-authored-by` trailers must not credit AI models or
  coding tools. Attribution of people remains allowed.

### Dependabot commit messages

Dependabot writes its own commit messages and offers no setting for subject
length, so some dependency updates fail the check and block the pull request.
The `Reword Dependabot commits` workflow amends the commit message on those
pull requests and force pushes the result back onto the branch. Only messages
that break the rules are changed. Shortened subjects lose no detail, because
Dependabot repeats the full name and both versions in the description and in
its updated-dependencies metadata.

The workflow needs a token with `Contents: read and write` on the repository,
either a fine-grained personal access token or a GitHub App installation
token. Store it as a Dependabot secret named `REWORD_PAT` under Settings,
Secrets and variables, Dependabot. Actions secrets do not work, because
workflows triggered by Dependabot can only read Dependabot secrets. A separate
token is required because pushes made with the automatic `GITHUB_TOKEN` do not
start new workflow runs, and CI therefore never runs against the amended
commit. Until the secret exists, the workflow logs a notice and stops without
blocking any pull request.

Use `--dry-run` to check the effect of the rewording on any commit without
amending it:

```shell
.github/scripts/reword-dependabot-commit.py --dry-run
```

## Maintainers

The following Trino and Trino Gateway maintainers are involved in Trino
Gateway, and can help with pull request reviews and merges.

* [:fontawesome-brands-github: chaho12 - Jaeho Yoo](https://github.com/chaho12)
* [:fontawesome-brands-github: ebyhr - Yuya Ebihara](https://github.com/ebyhr)
* [:fontawesome-brands-github: mosabua - Manfred Moser](https://github.com/mosabua)
* [:fontawesome-brands-github: oneonestar - Star Poon](https://github.com/oneonestar)
* [:fontawesome-brands-github: vishalya - Vishal Jadhav](https://github.com/vishalya)
* [:fontawesome-brands-github: wendigo - Mateusz Gajewski](https://github.com/wendigo)

## Contributor meetings

Contributor meetings are open to anyone and held every two weeks. [Meeting
notes and other details are available on GitHub](https://github.com/trinodb/trino-gateway/wiki/Contributor-meetings).

## Release process

A full release process consists a number of steps.

1. Create a release notes pull request including the following changes:
    - Add new release notes in `docs/release-notes.md`. Group the entries in
      the following sections, in this order, and omit a section without
      entries:
        - **General** for all changes that do not fit another section.
        - **Security** for authentication, authorization, and other security
          changes.
        - **UI** for changes to the web UI.
        - **Helm chart** for changes to the Trino Gateway Helm chart since the
          last chart release. Link these entries to the pull requests and
          issues in the [charts repository](https://github.com/trinodb/charts).
    - Reference a security vulnerability with an additional link after the
      pull request or issue link of the entry. Use the GHSA ID as the link text
      for a Trino Gateway security advisory, and the CVE ID for a
      vulnerability in a shipped component without an advisory, such as the
      JDK in the container image:

      ```markdown
      * Update the Java runtime in the Docker image to Amazon Corretto 25.0.5.1.2.
        ([#1438](https://github.com/trinodb/trino-gateway/issues/1438))
        ([CVE-2026-114938](https://www.cve.org/CVERecord?id=CVE-2026-114938))
      ```

    - With the first release of a new year, move the releases of the previous
      year to a separate page, as described in
      [Release notes for a new year](#release-notes-for-a-new-year).
    - Update `VERSION` in `docs/quickstart.md`. 
    
    See the [example pull request for Trino Gateway
  17](https://github.com/trinodb/trino-gateway/pull/792) for more details.

2. In parallel prepare a pull request to update the Trino Gateway Helm chart in
   the [charts repository](https://github.com/trinodb/charts):
    - Update `appVersion` to new version and `version` to the new version
      `1.x.0`, where `x` is the Trino Gateway version `charts/gateway/Chart.yaml`. For example, update to `appVersion: "17"` and `version: "1.17.0"`.
    - Update the links `charts/gateway/README.md`
    - Update the version table in `README.md`
    
    See the [example pull request for the 1.17.0 chart](https://github.com/trinodb/charts/pull/386) for more details.

3. Organize review and approval for the release notes PR.

4. Confirm that the team wants to proceed with a release via discussions in the
   developer syncs and the slack channel.

5. Confirm that the main branch builds are successful.

6. Merge the release notes pull request.

7. After the release notes PR is merged, kick off [the release
   workflow](https://github.com/trinodb/trino-gateway/actions/workflows/release.yml)
   to deploy the binaries to Maven Central. A successful release build performs
   the necessary commits, and pushes the binaries to Maven Central.

8. Wait until the workflow completes and until [the binaries available on Maven
   Central](https://repo1.maven.org/maven2/io/trino/gateway/gateway-ha/). A
   folder with the new version should be visible and the link in the release to
   the JAR must work.

9. Once the binaries are on Maven Central you can kick off the [release workflow
   for publishing the container image to Docker
   Hub](https://github.com/trinodb/trino-gateway/actions/workflows/release-docker.yml).

10. With the deployment completed, you can verify the container by pulling it
    down manually, for example with:

    ```shell
    docker pull trinodb/trino-gateway:17
    ```
    
    You can also verify availability at
    [https://hub.docker.com/r/trinodb/trino-gateway](https://hub.docker.com/r/trinodb/trino-gateway).

11. Push to the pull request in the charts repository and confirm that the build
    is now successful, since it can finally pull the referenced container image.

12. Once the PR in the charts repository completed, request review and approval
    and merge the PR to publish the Helm chart.

13. If the release fixes vulnerabilities with Trino Gateway security
    advisories, publish the advisories with the new version as the patched
    version. Then add the advisory links to the release notes in a follow-up
    pull request, since unpublished advisories are not accessible.

14. Announce the release on Trino Slack and LinkedIn.

15. Go back to reviewing PRs, writing code, and get ready for another release
    preparation.

### Release notes for a new year

The release notes page `docs/release-notes.md` contains the releases of the
current year. With the first release of a new year, move the releases of the
previous year to their own page:

1. Create `docs/release-notes-<year>.md` with the same title and introduction
   as the existing pages for other years.
2. Move the releases of that year to the new page, and change their headings
   from `###` to `##`.
3. Change the `(#breaking)` links in the moved entries to
   `(release-notes.md#breaking)`.
4. List the moved releases at the top of the **Older releases** section in
   `docs/release-notes.md`, in the same format as the existing entries. The
   `id` of each link keeps the anchor of the release, and the `moved` class
   redirects to the new page, so that existing links continue to work.
5. Start the `## <year>` section for the new year.
