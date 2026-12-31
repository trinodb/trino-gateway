# Security

Trino Gateway has its own security with its own authentication and authorization.
These features are used only to authenticate and authorize its user interface and
the APIs. All Trino-related requests are passed through to the Trino cluster
without any authentication or authorization check in Trino Gateway, unless the
optional client-certificate JWT bridge is configured.

## Trusted Trino clusters

Trino Gateway trusts the Trino clusters it routes to. Anyone who operates a
registered Trino cluster, or controls a proxy or load balancer in front of it,
is trusted like an operator of Trino Gateway itself:

- Trino Gateway forwards client requests to the Trino cluster, including the
  SQL text and credentials such as the `Authorization` header.
- Trino Gateway passes the responses of the Trino cluster through to the
  client, including the status, the headers, and the content.
- Trino Gateway uses the query IDs that a Trino cluster returns to route later
  requests for the query.
- Trino Gateway sends the credentials configured in `backendState` to every
  registered Trino cluster when it checks the cluster health.

Register only Trino clusters that you operate or trust. The `ADMIN` and `API`
roles give the same control over Trino clusters, through the web UI and the
[Gateway API](gateway-api.md), so grant both only to users you trust with this
access, as described in [Authorization](#authorization).

## Trusted external routing service

Trino Gateway trusts the [external routing service](routing-rules.md#use-an-external-service-for-routing-rules)
configured in `rulesExternalConfiguration`. Anyone who operates the external
routing service is trusted like an operator of Trino Gateway itself:

- Trino Gateway sends all request headers to the external routing service,
  except the headers listed in `excludeHeaders`. This includes credentials such
  as the `Authorization` header.
- The external routing service can override any header that Trino Gateway
  sends to the Trino clusters, including credentials such as the
  `Authorization` header and the user in the `X-Trino-User` header, unless the
  header is listed in `excludeHeaders`.

Use only an external routing service that you operate or trust. Add the
headers that the external routing service does not need, such as
`Authorization`, to `excludeHeaders`.

## Separate hostname for the web UI

Trino Gateway serves its own web UI and proxies the web UI of the Trino
clusters under `/ui`, on the same host and port. The browser treats both as one
origin, so a script that runs in the Trino web UI, for example through a
cross-site scripting bug, can read the login session of the Trino Gateway web
UI from browser storage.

To keep them apart, point two hostnames at the same Trino Gateway, for example
in DNS or in the load balancer:

- `gateway-admin.example.net` for the Trino Gateway web UI and the
  [Gateway API](gateway-api.md).
- `trino.example.com` for clients and the Trino web UI.

Set the `externalUrl` of each Trino cluster in the [Gateway API](gateway-api.md)
to the hostname for clients, or to the URL of the Trino cluster itself, because
the query links in the Trino Gateway web UI open `externalUrl` under `/ui`.

The browser keeps the login session of the Trino Gateway web UI separately for
each hostname, so the Trino web UI on the other hostname cannot read it.
Hostnames under the same parent domain, such as `gateway-admin.example.com` and
`trino.example.com`, can still set cookies for each other, so for full
separation use different registrable domains, such as `example.net` and
`example.com` in the preceding list. With
[OAuth authentication](#oauthopenidconnect), use the hostname of the Trino
Gateway web UI in `redirectUrl` and `redirectWebUrl`.

Trino Gateway still serves all paths on both hostnames. In the load balancer,
allow only the path prefixes that Trino Gateway routes to Trino clusters on the
hostname for clients: the `statementPaths` (`/v1/statement` by default),
`/v1/query`, `/v1/spooled`, `/v1/info`, `/v1/node`, `/ui`, `/oauth2`, and the
paths matching `extraWhitelistPaths`. Block the same paths on the hostname for
the Trino Gateway web UI. Otherwise a link can still open both web UIs on one
hostname.

## Client certificate JWT bridge

For environments where clients authenticate to Trino with mTLS certificates,
Trino Gateway can bridge validated client certificate identity to backend Trino
by minting a short-lived signed JWT and forwarding the request with
`Authorization: Bearer <token>`.

This mode is opt-in and is active when the `clientCertificateJwtAuthentication`
block is present in the config. It applies to every request the gateway forwards
to a backend cluster, except the browser and health endpoints that cannot present
a client certificate: `/ui`, `/oauth2`, `/v1/info` and `/v1/node`. Defining it
this way - as everything that is proxied, minus an explicit exemption list -
means Trino endpoints added in the future, and any path added through
`extraWhitelistPaths`, are authenticated rather than silently skipped.

```yaml
requestAnalyzerConfig:
  # Required when client certificate authentication is configured (mapping
  # pattern/file, or the clientCertificateJwtAuthentication block). No default.
  # Use SUBJECT_DN to match Trino's own certificate authentication, which maps
  # the whole subject DN. Any other value (CN, OU, ...) extracts that RDN from
  # the subject DN first and maps only its value - see the note below.
  clientCertificateIdentityField: SUBJECT_DN
  # Optional. Mutually exclusive with clientCertificateUserMappingFile.
  clientCertificateUserMappingPattern:
  # Optional. Mutually exclusive with clientCertificateUserMappingPattern.
  clientCertificateUserMappingFile:

clientCertificateJwtAuthentication:
  # Optional. Defaults to sub.
  jwtPrincipalClaim: sub
  # Optional. Configure only if backend Trino validates audience.
  jwtAudiences:
    - trino
  # Optional. Configure only if backend Trino validates issuer.
  jwtIssuer:
  # Optional. Configure only if JWT verification uses a key id.
  jwtKeyId:
  # Required.
  jwtSigningKeyPair:
    privateKey: <bridge_private_key_path>
    publicKey: <bridge_public_key_path>
  # Optional. Defaults to false. When true, requests on the authenticated
  # paths described above are rejected with 401 if no client certificate
  # identity could be resolved, instead of being forwarded unauthenticated by
  # the bridge. This does not affect the HTTPS listener's TLS handshake, which
  # always requests but never requires a client certificate (see below), so
  # the UI and other authentication methods on the gateway are unaffected.
  clientCertificateRequired: false
  # Optional. Defaults to false. When true, the bridge also overwrites the
  # X-Trino-User and X-Trino-Original-User headers with the certificate
  # identity, so the backend session user matches the certificate principal.
  # Leave false to preserve a client-supplied X-Trino-User (impersonation),
  # see below.
  overrideTrinoUser: false
```

When using this bridge:

- the gateway requests, but does not require, client certificates on its
  HTTPS listener (`ClientCertificate.REQUESTED`, not `NEED`); this is
  intentional, since the listener is shared with the gateway's own UI and
  API, which do not authenticate with client certificates, and enforcing a
  mandatory client certificate at the TLS layer would block them
- to require a client certificate specifically for Trino query traffic, set
  `clientCertificateRequired: true` under `clientCertificateJwtAuthentication`
  rather than trying to make the TLS listener mandatory
- configure TLS on Trino Gateway to require and validate client certificates
- the certificate identity selected by `requestAnalyzerConfig` can be mapped
  with Trino-style user-mapping rules before the JWT is created; see
  [certificate identity and user mapping](#certificate-identity-and-user-mapping)
  before copying rules from a cluster
- configure Trino with JWT authentication using the matching public key
- the signing key pair can be RSA or EC; the gateway selects the matching JWT
  algorithm automatically

### Certificate identity and user mapping

Trino's own certificate authentication applies
[user mapping](https://trino.io/docs/current/security/user-mapping.html) to the
**whole subject DN** of the client certificate, as rendered by
`X500Principal.toString()`. Setting `clientCertificateIdentityField: SUBJECT_DN`
reproduces that exactly, so user mapping rules can be copied from a cluster's
`http-server.authentication.certificate.user-mapping.*` configuration and behave
identically on the gateway.

Any other value of `clientCertificateIdentityField` is a gateway-specific
convenience: the named RDN is extracted from the subject DN first (the
leaf-most one, if the DN repeats it) and the mapping rules are applied to that
value alone. **Rules written for Trino do not carry over unchanged in this
mode.** A rule such as `{"pattern": "CN=admin,.*", "allow": false}` matches a
DN, not a bare `admin`, so it would stop matching - and stop denying - while a
trailing catch-all rule still maps the principal through. The gateway refuses
to start on that combination: a mapping file containing `"allow": false` rules
requires `clientCertificateIdentityField: SUBJECT_DN`. Either use `SUBJECT_DN`,
or rewrite the rules against the extracted value.

A certificate whose selected RDN carries a hex-encoded (BER) attribute value is
rejected rather than mapped, since there is no meaningful text identity to
extract from it.

### Impersonation

The bridge replaces the `Authorization` header, and - only when
`overrideTrinoUser` is enabled - the user headers; it does not otherwise strip
or overwrite an `X-Trino-User` header the client sends. If a client presents a
certificate mapped to `alice` but also sends `X-Trino-User: bob`, Trino
receives a JWT authenticating the principal as `alice` and a session user of
`bob`. Trino resolves this the same way it would for a direct mTLS
connection: it checks whether the principal is allowed to run queries as the
session user (impersonation), and grants it unless the cluster's system
access control says otherwise. With no `access-control.properties`
configured, Trino's default `AllowAllSystemAccessControl` permits any
principal to impersonate any user, so `alice`'s certificate would let her run
queries on the backend cluster as `bob`. This is independent of the gateway's
own routing and query-history records, which use the certificate identity
(`alice`) once the client certificate is present - it is specifically the
backend Trino cluster's session user, and whatever query history and
row/column access control it drives, that is affected.

To make the backend session user always match the certificate identity, set
`overrideTrinoUser: true`. The bridge then overwrites both `X-Trino-User` and
`X-Trino-Original-User` with the mapped certificate identity, so `alice`'s
certificate always runs as `alice` and the gateway and cluster records agree.
Both headers matter: Trino builds the session's *original* identity from
`X-Trino-Original-User` and evaluates `checkCanSetUser` and
`checkCanImpersonateUser` against it, so pinning only `X-Trino-User` would
leave part of the backend identity client-controlled. `X-Trino-Original-Roles`
is forwarded unchanged, because Trino validates those roles against the
original identity, which is now pinned to the certificate identity. Note that
enabling this disables `SET SESSION AUTHORIZATION` for clients behind the
gateway, which is the intended effect. This is left off by default so that a
client can still request a session user for impersonation.

The certificate-to-JWT bridge on its own does not close this off - the
identity guarantee it provides is about authentication (who the client is),
not authorization (who they're allowed to act as). To restrict impersonation,
configure Trino's file-based system access control
(`access-control.name=file`) on the backend cluster and add impersonation
rules to its rules file restricting which principals may run queries as which
users. See the [Trino system access control
documentation](https://trino.io/docs/current/security/file-system-access-control.html)
for details.

## TLS configuration

All authentication and authorization mechanisms require configuring TLS as the
foundational layer. Your site or cloud environment may already have a load balancer
or proxy server configured and running with a valid, globally trusted TLS certificate.
In this case, you can work with your network administrators to set up your Trino
Gateway behind the load balancer.

You can also configure an end-to-end TLS connection using Trino Gateway.
This requires you to obtain and install a TLS certificate and configure Trino
Gateway to use it for client connections. The following configuration
enables TLS for Trino Gateway.

```yaml
serverConfig:
    http-server.http.enabled: false
    http-server.https.enabled: true
    http-server.https.port: 8443
    http-server.https.keystore.path: certificate.pem
    http-server.https.keystore.key: changeme
```

For advanced configurations, refer to the [Trino
TLS documentation](https://trino.io/docs/current/security/tls.html)
for more details.


## Authentication

The authentication would happen on https protocol only. Add the
`authentication:` section in the config file and configure one or more method
blocks (`oauth` and/or `form`) — configuring a block is what enables that method.
The `defaultType` property then sets the order the methods are tried in and which
appear on the login page; it accepts either a single value (`defaultType: "form"`)
or a list (`defaultType: ["oauth", "form"]`), where the first entry is the primary
(pre-selected) method on the login page and the rest are fallbacks.
Following types of the authentications are supported.

> **What `defaultType` controls (and what it doesn't):** Configuring an `oauth`
> or `form` block is what makes that method *accepted* by the gateway — the
> authentication chain always accepts every configured method, so a configured
> method can never be dropped by leaving it out of `defaultType`. `defaultType`
> only sets two things: the order methods are tried in (fallback priority) and
> which method(s) the login page advertises. A configured method that is not
> listed in `defaultType` is still accepted by the API; it is simply not shown on
> the login page. This is what lets humans sign in through the primary method
> (for example `oauth`) while automation keeps using form/basic auth.

> **Login page vs. API fallback:** By default the login page offers every
> configured *and listed* authentication method (the first is pre-selected, and
> any additional methods are shown as options to switch between). Set
> `showFirstTypeOnly: true` to restrict the login page to only the first such
> method. This affects the login page only — the authentication chain still
> accepts every configured method, so API clients keep their multi-method
> fallback (for example, form/basic auth for automation even when `oauth` is
> listed first and shown on the login page):
>
> ```yaml
> authentication:
>   defaultType: ["oauth", "form"]
>   showFirstTypeOnly: true  # login page shows only oauth; API still accepts form/basic
> ```

> **When none of the listed methods is configured:** the login page falls back to
> the methods that *are* configured, so it never renders empty and the gateway
> still boots. For example, `defaultType: "oauth"` with only a `form` block
> configured shows the form login (and a warning is logged). Startup fails fast
> only when a `defaultType` entry is unknown/misspelled, when `defaultType` is
> empty, or when no `oauth`/`form` block is configured at all.

> **Migrating from the scalar `defaultType`:** Earlier releases configured a
> single string `defaultType: "form"`. That form still works unchanged — a scalar
> is bound as a one-element list — so existing configurations keep booting without
> edits. Use the list form (`defaultType: ["oauth", "form"]`) to choose which
> configured methods the login page shows and in what order (the first entry is
> the primary method). Listing a method does not enable it; each method is enabled
> by its own `oauth`/`form` block.

### OAuth/OpenIDConnect

It can be configured as below

```yaml
authentication:
  defaultType: ["oauth"]
  oauth:
    issuer:
    clientId:
    clientSecret:
    tokenEndpoint:
    authorizationEndpoint:
    jwkEndpoint:
    redirectUrl:
    redirectWebUrl: 
    userIdField:
    scopes:
      - s1
      - s2
      - s3
```

Set `issuer` to the issuer of the identity provider. Trino Gateway rejects ID
tokens with a different issuer. The value must match the `iss` claim of the
tokens exactly, including any trailing slash.

Trino Gateway accepts only ID tokens with `clientId` in the `aud` claim, which
OpenID Connect requires in every ID token. It rejects ID tokens that the
identity provider issues for other applications. Set `audiences` to a list of
accepted audiences to use instead of `clientId`.

When Trino Gateway rejects an ID token with a valid signature because of its
issuer or audience, it logs a warning with the value from the token and the
configured values.

Set the `privilegesField` to retrieve privileges from an OAuth claim.

After an OAuth login, Trino Gateway hands the token to the web UI in the
`token` cookie. Logging out deletes the cookie in the browser, but does not
revoke the token. A copy of the token stays valid until it expires, as set by
the `exp` claim from the identity provider.

### Note

- For OAuth Trino Gateway uses `oidc/callback` where as Trino uses `oauth2` path
- Trino Gateway should have its own client id
- All the Trino clusters should have a single client id.
- Trino Gateway needs to pass thorugh the Trino Oauth2 requests only to one of the clusters.
- One way to handle it is to set a special rule like below:
```yaml
  ---
  name: "Oauth requests"
  description: "Oauth requests need to go to a single backed"
  condition: "request.getRequestURI.startsWith(\"/oauth2\")"
  actions:
    - "result.put(\"routingGroup\", \"oauth2-handler\")"
```
- That also means you need to have a cluster with that routing group.
- It's ok to replicate an existing Trino cluster record with a different name for that purpose.

### Form/Basic authentication

The authentication happens with the pre-defined users from the configuration
file. To define the preset user use the following section.
Please note that 'privileges' can only be a combination of 'ADMIN', 'USER', and 'API', with '_' used for segmentation.

```yaml
presetUsers:
  user1:
    password: <password>
    privileges: ADMIN_USER
  user2:
    password: <password>
    privileges: API
```

Also provide a signing key pair in RSA or EC format.

```yaml
authentication:
  defaultType: ["form"]
  form:
    selfSignKeyPair:
      privateKey: <private_key_path>
      publicKey: <public_key_path>
```

A login session expires `sessionTimeout` after login, regardless of activity.
It defaults to `30m`, must be at least `1m`, and the user has to log in again.
Logging out removes the session token from the browser, but does not revoke it.
A copy of the token stays valid until the session expires.

```yaml
authentication:
  defaultType: ["form"]
  form:
    sessionTimeout: 1h
    selfSignKeyPair:
      privateKey: <private_key_path>
      publicKey: <public_key_path>
```

With a `form` block, Trino Gateway also accepts the same credentials in an
`Authorization: Basic` header on the web UI and the Trino Gateway API, for
example for automation. This applies to preset users and to
[LDAP](#formldap), and regardless of the methods listed in `defaultType`. Set
`basicAuthEnabled` to `false` to accept these credentials only through the
login form:

```yaml
authentication:
  defaultType: ["form"]
  form:
    basicAuthEnabled: false
    selfSignKeyPair:
      privateKey: <private_key_path>
      publicKey: <public_key_path>
```

A failed login with a user name and password, from the login form or with
HTTP Basic authentication, returns HTTP status 403. Trino Gateway logs it at
the `DEBUG` level with the user name, and the failed requests are recorded in
the HTTP request log. Like Trino, Trino Gateway does not limit the number of
login attempts. Use the lockout policies of your LDAP server, and rate limiting
in a load balancer or reverse proxy in front of Trino Gateway, to protect
against password guessing.

Trino Gateway accepts these logins over HTTP as well, which sends the password
in clear text. Use [HTTPS](#tls-configuration) whenever form or LDAP
authentication is configured.

### Form/LDAP

LDAP requires both random key pair and config path for LDAP

```yaml
authentication:
  defaultType: ["form"]
  form:
    ldapConfigPath: <ldap_config_path>
    selfSignKeyPair:
      privateKey: <private_key_path>
      publicKey: <public_key_path>
```

### JWT authentication

JWT (JSON Web Token) authentication enables access to Trino Gateway
without interactive login. This is useful for integration with external identity providers.

JWT authentication supports three key sources:

- **Public key file**: A PEM-encoded RSA or EC public key file
- **HMAC secret file**: A file containing the HMAC secret
- **JWKS URL**: A URL to a JSON Web Key Set (for dynamic key retrieval)

Public key files and JWKS endpoints support RS256, ES256, ES384, and ES512.
The gateway selects the verification algorithm from the public key type
and EC curve.

```yaml
authentication:
  defaultType: "jwt" # Using JWT authentication
  jwt:
    # Configure exactly one key source: publicKeyFile, hmacSecretFile, or jwksUrl.
    publicKeyFile: "/etc/trino-gateway/jwt-public-key.pem"

    # Required issuer - tokens must have this issuer claim
    requiredIssuer: "https://idp.example.com"

    # Required audience - tokens must have this audience claim
    requiredAudience: "trino-gateway"

    # JWT claim field containing the principal/username (default: "sub")
    principalField: "sub"

    # User mapping (optional) - transform the principal to a different username
    # Use either userMappingPattern OR userMappingFile, not both
    userMappingPattern: "(.*)@example\\.com"  # Extracts username before @
    # userMappingFile: "/etc/trino-gateway/user-mapping.json"
```

**Example with JWKS URL:**

```yaml
authentication:
  jwt:
    jwksUrl: "https://login.microsoftonline.com/tenant-id/discovery/v2.0/keys"
    requiredIssuer: "https://login.microsoftonline.com/tenant-id/v2.0"
    requiredAudience: "api://trino-gateway"
    principalField: "preferred_username"
    userMappingPattern: "(.*)@company\\.com"
```

When using JWT authentication, clients include the token in the Authorization header:

```
Authorization: Bearer <jwt-token>
```

## Authorization

Trino Gateway supports the following roles, each configured as a regex under
the matching lowercase key in `authorization`. Trino Gateway matches each role
independently:

- `ADMIN`: manage Trino clusters and routing rules in the web UI, view the
  query history of all users, and read the
  [metrics and JMX endpoints](operation.md#monitoring). The web UI also
  requires the `USER` role, so grant `ADMIN` together with `USER`. `ADMIN`
  alone still allows changing Trino clusters and routing rules through the web
  UI endpoints, so it needs the same trust in any combination. Authoring
  routing rules is equivalent to running code in the Trino Gateway process, as
  described in [Routing rules](routing-rules.md).
- `API`: add, update, delete, activate, and deactivate Trino clusters with the
  [Gateway API](gateway-api.md), for example from deployment automation, and
  read the [metrics and JMX endpoints](operation.md#monitoring), for example
  from Prometheus. This is the same control over Trino clusters that the
  `ADMIN` role has in the web UI, and needs the same trust.
- `USER`: log in to the web UI, and view the dashboard, the Trino clusters, and
  their own query history. Every user of the web UI needs this role.

Trino Gateway decides from the package of a resource class. Like Trino, it
requires the `ADMIN` or `API` role for every resource outside the
`io.trino.gateway` package and its subpackages that has no `@RolesAllowed`
annotation. This covers the metrics and JMX endpoints, and the resources of
custom modules listed under `modules` in the configuration. Inside
`io.trino.gateway`, a resource method without `@RolesAllowed` on the method or
its class is served without authentication. Trino Gateway uses this for its
health checks, login endpoints, web UI page and assets, public backend API, and
proxied Trino requests.

Put a custom module in a package of your own, so that none of its resources
is accessible without authentication. A custom resource can set other roles
with `@RolesAllowed`, for example `@RolesAllowed("USER")`.

A request from an authenticated user who lacks the role it requires fails with
HTTP status `403`, and the `code` in the response body is `403` as well.

Users with attributes next to the role will be giving those privileges the
users. You can use the preset users defined in the yaml file. 
LDAP Authorization is also supported by adding user attribute configs in file.
An OAuth claim can be used by setting the `privilegesField` in the OAuth
configuration.

Trino Gateway matches each regex against the whole privilege string of a user:

- For a preset user, the `privileges` value, such as `ADMIN_USER`.
- For OAuth, the groups from the `privilegesField` claim, joined with `_`, or
  the claim value itself when the claim is a single string.
- For LDAP, one line per value of the group member attribute, in the form
  `<attribute>: <value>`, such as
  `memberOf: CN=gateway-admins,OU=groups,DC=example,DC=com`.

Write each regex so that it matches only complete names. For example,
`(.*_)?ADMIN(_.*)?` matches `ADMIN` and `ADMIN_USER`, but not
`ADMINISTRATORS` or `NOTADMIN`, which a regex such as `(.*)ADMIN(.*)` matches
as well. Because Trino Gateway joins OAuth groups with `_`, avoid `_` in the
names of the groups that grant a role. For LDAP, include the delimiters of the
group name, such as `(?s).*CN=gateway-admins,.*`, which does not match
`CN=gateway-admins-readonly`. The `(?s)` flag lets `.*` span the lines of
users that belong to several groups.

The match is case-sensitive. When the names can come in another case, add the
`(?i)` flag, such as `(?i)(.*_)?ADMIN(_.*)?` for OAuth groups like `admin`, or
`(?si)` for an LDAP server that returns `cn=gateway-admins`.

- Check out [LDAPTestConfig.yml](https://github.com/trinodb/trino-gateway/blob/main/gateway-ha/src/test/resources/auth/ldapTestConfig.yml) file for config details

```yaml
# Each role is a regex that must match the whole privilege string
authorization:
  admin: (?s).*CN=gateway-admins,.*
  user: (?s).*CN=gateway-users,.*
  api: (?s).*CN=gateway-api,.*
  ldapConfigPath: '<ldap_config_path>'
```

The LDAP config file should have the following contents:

```yaml
  ldapHost: '<ldap sever>'
  ldapPort: <port>
  useTls: <true/false>
  useSsl: <true/false>
  ldapAdminBindDn: <>
  ldapUserBaseDn: <>
  ldapUserSearch: <>
  ldapUserDnPattern: <optional, enables direct bind>
  ldapGroupMemberAttribute: <>
  ldapAdminPassword: <>
  ldapTrustStorePath: <for a secure ldap connectivity>
  ldapTrustStorePassword: '<for a secure ldap connectivity>'
  poolMaxIdle: 8
  poolMaxTotal: 8
  poolMinIdle: 0
  poolTestOnBorrow: true
  ldapAdDomainScopeControl: false
```

Set `ldapAdDomainScopeControl` to `true` when searching an Active Directory
domain root such as `DC=example,DC=com` and you want to suppress subordinate
referrals like `DomainDnsZones` and `ForestDnsZones` while still searching all
users in the domain. The default is `false`.

### Direct bind

By default the gateway authenticates a user in two steps. It binds with
`ldapAdminBindDn` and `ldapAdminPassword`, searches for the user entry under
`ldapUserBaseDn` with `ldapUserSearch`, and then binds as the DN it found.

If the user DN can be derived from the login name, set `ldapUserDnPattern` to
skip the search and bind directly:

```yaml
  ldapUserDnPattern: 'uid=${USER},ou=people,dc=example,dc=com'
```

The `${USER}` placeholder is replaced with the login name, escaped according to
the DN escaping rules. A bind with an empty password is rejected before it
reaches the server, because some directory servers treat it as an anonymous
unauthenticated bind and answer with success.

The pattern is validated while the configuration is loaded. It must contain the
`${USER}` placeholder, otherwise every login would bind as the same DN, and it
must resolve to a valid DN. An invalid pattern fails the startup instead of
failing every login attempt.

When `ldapUserDnPattern` is not set, the search based flow is used, so existing
configurations are unaffected.

LDAP authorization still performs a search to read
`ldapGroupMemberAttribute`, and therefore still requires `ldapAdminBindDn`.
Direct bind removes the need for an admin account only when LDAP authorization
is not used.

### Default privileges

By default, a user who doesn't match a preset user, an LDAP group, or an OAuth
`privilegesField` claim resolves to no privileges and is denied access. To instead
give every such user a baseline set of privileges, set `enableDefaultPrivilege: true`
under `authorization:` and configure the baseline in `defaultPrivilege`. This is
especially useful when `oauth` is used as (one of) the `defaultType` for
authentication, since SSO users typically aren't individually preset but should
still get at least `USER` access after logging in.

```yaml
authorization:
  admin: (.*_)?ADMIN(_.*)?
  user: (.*_)?USER(_.*)?
  api: (.*_)?API(_.*)?
  enableDefaultPrivilege: true
  defaultPrivilege: "USER"
```

With the configuration above, any authenticated user not otherwise matched
receives `USER` privileges (view access), while users explicitly listed in
`presetUsers`, resolved via LDAP, or matched via an OAuth claim keep their own
configured privileges instead.

> **LDAP is authoritative when configured.** `defaultPrivilege` only applies to
> users that aren't preset and aren't resolved through LDAP — typically OAuth/SSO
> (or passwordless) users. When `authorization.ldapConfigPath` is set, a user that
> LDAP resolves with no groups (an empty search result) is denied access rather
> than falling back to `defaultPrivilege`, so a misconfigured LDAP search (wrong
> base DN, member attribute, etc.) cannot silently widen access. Preset users with
> empty privileges still fall back to `defaultPrivilege`.

To deny access to every unrecognized user, leave `enableDefaultPrivilege` unset
(it defaults to `false`), in which case `defaultPrivilege` is ignored entirely and
unmatched users get no privileges:

```yaml
authorization:
  admin: (.*_)?ADMIN(_.*)?
  user: (.*_)?USER(_.*)?
  api: (.*_)?API(_.*)?
  enableDefaultPrivilege: false   # the default; unmatched users are denied
```

Even with `enableDefaultPrivilege: true`, a `defaultPrivilege` that is missing,
empty, or `NONE` (case-insensitive) resolves unrecognized users to no privileges,
so they are denied access regardless of the `admin`, `user`, and `api` regexes.
This makes the deny-by-default intent explicit while the feature is otherwise
enabled.

## User mapping

User mapping for [JWT authentication](#jwt-authentication) transforms the
principal from the token before it is used for authorization decisions. OAuth2
and form authentication do not support user mapping. The client certificate JWT
bridge has separate user mapping properties, described in
[certificate identity and user mapping](#certificate-identity-and-user-mapping).

User mapping is useful for:

- Extracting usernames from email addresses (e.g., `john.doe@company.com` → `john.doe`)
- Normalizing usernames to a specific case
- Denying access to specific users or patterns
- Mapping external identity provider names to internal usernames

### How user mapping works

1. **Input**: The value of the JWT claim specified by `principalField`
   (default: `sub`)

2. **Transformation**: The principal is matched against user mapping rules
   - Rules are evaluated in order until a match is found
   - Each rule contains a regex pattern and optional transformation
   - If no rule matches, authentication fails

3. **Output**: The mapped username used for authorization
   - The mapped user is checked against the authorization manager
   - Privileges (admin, user, api) are determined based on the mapped identity

### Configuration options

User mapping can be configured in two ways:

**Simple pattern (inline regex):**

```yaml
authentication:
  jwt:
    publicKeyFile: "/etc/trino-gateway/jwt-public-key.pem"
    principalField: "email"
    userMappingPattern: "(.*)@company\\.com"
```

This pattern extracts the first capture group as the username. For example,
`alice@company.com` becomes `alice`.

**Rules file (advanced):**

```yaml
authentication:
  jwt:
    publicKeyFile: "/etc/trino-gateway/jwt-public-key.pem"
    principalField: "sub"
    userMappingFile: "/etc/trino-gateway/user-mapping.json"
```

### User mapping rules file format

The rules file is a JSON file with an array of rules:

```json
{
  "rules": [
    {
      "pattern": "(.*)@banned-domain\\.com",
      "allow": false
    },
    {
      "pattern": "admin@company\\.com",
      "user": "super-admin"
    },
    {
      "pattern": "(.*)@company\\.com",
      "user": "$1",
      "case": "LOWER"
    },
    {
      "pattern": "(.*)",
      "user": "$1"
    }
  ]
}
```

**Rule properties:**

| Property  | Required | Default | Description |
|-----------|----------|---------|-------------|
| `pattern` | Yes      | -       | Regex pattern to match against the principal |
| `user`    | No       | `$1`    | Replacement string (supports regex capture groups) |
| `allow`   | No       | `true`  | Set to `false` to deny matching principals |
| `case`    | No       | `KEEP`  | Case transformation: `KEEP`, `LOWER`, or `UPPER` |

**How rules are evaluated:**

1. Rules are evaluated in order from first to last
2. The first matching rule determines the result
3. If `allow` is `false`, authentication fails with "Principal is not allowed"
4. If `allow` is `true` (default), the `user` replacement is applied
5. Capture groups from the pattern can be referenced in `user` (e.g., `$1`, `$2`)
6. If no rule matches, authentication fails

### User mapping examples

**Example 1: Strip email domain**

Pattern: `(.*)@.*`

| Input | Output |
|-------|--------|
| `alice@company.com` | `alice` |
| `bob@external.org` | `bob` |

**Example 2: Allow only specific domain and lowercase**

Rules file:
```json
{
  "rules": [
    {
      "pattern": "(.*)@company\\.com",
      "user": "$1",
      "case": "LOWER"
    }
  ]
}
```

| Input | Output |
|-------|--------|
| `Alice@company.com` | `alice` |
| `Bob@COMPANY.COM` | No match (domain is case-sensitive) |
| `carol@external.com` | No match (authentication fails) |

**Example 3: Deny specific users**

Rules file:
```json
{
  "rules": [
    {
      "pattern": "service-account-blocked",
      "allow": false
    },
    {
      "pattern": "(.*)",
      "user": "$1"
    }
  ]
}
```

| Input | Output |
|-------|--------|
| `service-account-blocked` | Denied |
| `alice` | `alice` |

## Web page permissions

By default, all pages are accessible to all roles.
To limit page access, you can set page permissions by pages 
and `_` as separator field.

The following pages are available:

- `dashboard`
- `cluster`
- `resource-group`
- `selector`
- `history`

```yaml
# admin/api can access all pages, while user can only access dashboard/history
pagePermissions:
  admin: 
  user: dashboard_history 
  api: 
```

## Extra: Self-signed certificate in Trino Gateway

If Trino Gateway is using a self-signed certificate, client should use the
`--insecure` config.

```shell
java -jar trino-cli-executable.jar --server https://localhost:8443 --insecure
```

## Extra: Self-signed certificate in Trino <a name="cert-trino"></a>

If Trino is using a self-signed certificate, the following JVM config for
Trino Gateway should be added:

```properties
-Djavax.net.ssl.trustStore=<truststore file>
-Djavax.net.ssl.trustStorePassword=<truststore password>
```

If you want to skip the hostname validation for a self-signed certificate, 
the `serverConfig` configuration should contain the following:

```yaml
serverConfig:
  proxy.http-client.https.hostname-verification: false
  monitor.http-client.https.hostname-verification: false
```
