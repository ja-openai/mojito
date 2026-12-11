---
layout: doc
title:  "Authentication (Spring Boot 3 on master)"
categories: guides
permalink: /docs/guides/authentication-springboot3/
---

{{ site.mojito_green }}'s default setup comes with a `form login` authentication backed by the database.

    l10n.security.authenticationType=DATABASE
    
Other types of authentication can be used in conjunction with the default `form login`. This enables to have a dual 
authentication scheme (potentially `OAuth` for regular users and `form login` to support tools and API integrations 
like the `CLI`.

Change or add an authentication mechanisms by updating the configuration. Eg. to add OAuth2 append it to the end

    l10n.security.authenticationType=DATABASE,OAUTH2
        
You can chosse to either show the {{ site.mojito_green }}'s login page or to automatically redirect to another page.
Eg. to redirect to Github OAuth when the not authenticated
    
    l10n.security.unauth-redirect-to=/login/oauth2/authorization/github

If the redirect is enabled, it is still possible to access {{ site.mojito_green }}'s login page.
               
### OAuth 2

{{ site.mojito_green }} supports `OAuth 2` using standard
[Spring Security OAuth 2.0 Login configuration](https://docs.spring.io/spring-security/reference/6.5/servlet/oauth2/login/index.html)
 with a few additional {{ site.mojito_green }} settings to customize the UI and how the user name is extracted from the user information payload. 

#### Example with GitHub

Create a `GitHub OAuth app` with `Authorization callback URL`: `http://localhost:8080/login/oauth2/code/github`.
 This URI maps to the `redirect_uri` in OAuth and to `preEstablishedRedirectUri` in Spring settings. 
 The `clientId` and `clientSecret` are available once the app has been created. The homepage URL should not matter
but can be set to: `http://localhost:8080/`

Settings to be added, substituting the client `id` and `secret`:
  
    spring.security.oauth2.client.registration.github.client-id={ACTUAL_VALUE}
    spring.security.oauth2.client.registration.github.client-secret={ACTUAL_VALUE}
    spring.security.oauth2.client.registration.github.provider=github
    l10n.security.oauth2.github.ui-label-text=Github
    l10n.security.oauth2.github.common-name-attribute=name

#### Multiple registrations and providers 

Multiple OAuth registrations and providers can be specified, see 
[Spring Security documentation](https://docs.spring.io/spring-security/reference/6.5/servlet/oauth2/login/index.html)
for more details. 

A configuration could look similar to this:

    spring.security.oauth2.client.registration.[registrationId].client-id={ACTUAL_VALUE}
    spring.security.oauth2.client.registration.[registrationId].client-secret={ACTUAL_VALUE}
    spring.security.oauth2.client.registration.[registrationId].scope=user
    spring.security.oauth2.client.registration.[registrationId].redirect-uri={baseUrl}/login/oauth2/code/{registrationId}
    spring.security.oauth2.client.registration.[registrationId].authorization-grant-type=authorization_code
    spring.security.oauth2.client.registration.[registrationId].client-authentication-method=client_secret_post
    spring.security.oauth2.client.registration.[registrationId].client-name={ACTUAL_VALUE} 
    
    spring.security.oauth2.client.provider.[providerId].token-uri=https://authhost.com/oauth/token/
    spring.security.oauth2.client.provider.[providerId].authorization-uri=https://authhost.com/oauth/authorize/
    spring.security.oauth2.client.provider.[providerId].user-info-uri=https://authhost.com/api/user
    spring.security.oauth2.client.provider.[providerId].user-name-attribute=username 
    
    l10n.security.oauth2.[registrationId].ui-label-text=My Personal OAuth

### LDAP

{{ site.mojito_green }} can use an external `LDAP` server for authentication
(default uses database) by setting the following properties. The server and
port should be included in `l10n.security.ldap.url`.

    l10n.security.authenticationType=LDAP
    l10n.security.ldap.url=ldap://${HOST}:${PORT}/${ROOT}
    l10n.security.ldap.root=${ROOT}
    l10n.security.ldap.userSearchBase=${USER_SEARCH_BASE}
    l10n.security.ldap.userSearchFilter=${USER_SEARCH_FILTER}
    l10n.security.ldap.groupSearchBase=${GROUP_SEARCH_BASE}
    l10n.security.ldap.groupSearchFilter=${GROUP_SEARCH_FILTER}
    l10n.security.ldap.groupRoleAttribute=${GROUP_ROLE_ATTR}
    l10n.security.ldap.managerDn=${MANAGER_DN}
    l10n.security.ldap.managerPassword=${MANAGER_PASSWORD}


With `LDAP`, the database is still used to store information about the users
but the server won't contain credentials.
 
When a user logs in via `LDAP` and there is no matching user in {{ site.mojito_green }}, a new
 user is automatically created using the information provided by the `LDAP` server.

The [user management]({{ site.url }}/docs/guides/manage-users) is different
compared to when using the database. The CLI to manage users will only 
change the users in {{ site.mojito_green }} and won't interact with the `LDAP` server. This
means you can't change a user password using this command. 

As of now, there is no real need to manage users with the CLI when using `LDAP`
 as no authorization is implemented yet nor any useful information can be
 added. Later it could be used to change a user role, add a profile pic, etc.
 
### Pre-authenticated with Header 
 
If the authentication is performed by an external system, header pre-authentication can be turn on with following
configuration:

    l10n.security.authenticationType=HEADER,DATABASE
    
 The username is read from the `x-forwarded-user` http header. 

### React Stateless Auth Modes

The web UI can operate without Mojito-managed sessions by enabling stateless mode and choosing an auth type:

```
l10n.security.stateless.enabled=true
l10n.security.stateless.type=MSAL   # or CLOUDFLARE
```

- `MSAL` keeps the existing Azure AD SPA integration and requires the `l10n.security.stateless.msal.*`
  properties that were previously supported.
- `CLOUDFLARE` trusts Cloudflare Access to inject the `CF-Access-Jwt-Assertion` header. When calling the backend
  locally (without the Access proxy), you can mimic the header by providing an optional value:

  ```
  l10n.security.stateless.cloudflare.local-jwt-assertion=<copied-jwt-for-local-testing>
  ```

  The UI attaches this value to API requests only when present so production traffic continues to rely on the
  proxy-managed header.

  Similarly on the CLI, use `export L10N_RESTTEMPLATE_HEADER_HEADERS_CF_ACCESS_TOKEN=<value>` 

### Repository-scoped service tokens

An administrator can assign `USER_PUSH_PULL_BY_REPO` to a dedicated account whose username
matches the service JWT's `common_name`. Use one repository access option per `user-create`
or `user-update` command. For example, to allow two existing repositories, run

```sh
mojito user-update --username catalog-service --role USER_PUSH_PULL_BY_REPO --repository-access-allow=12,34
```

| Option | Repositories available to a scoped account |
| --- | --- |
| `--repository-access-allow=12,34` | Only repositories 12 and 34 |
| `--repository-access-deny=12,34` | All except 12 and 34, including future repositories |
| `--repository-access-allow-all=true` | All current and future repositories |
| `--repository-access-allow-all=false` | None, with an explicit empty grant |
| `--repository-access null` | None, with the grant reset to SQL `NULL` |

A new account defaults to SQL `NULL`. A scoped account with no grant keeps its role and
reserved username. Each option replaces the entire grant. Omit the option on update to
keep the current grant.

For `PATCH /api/users/{userId}`, omit `repositoryAccess` to preserve it, send
`{"repositoryAccess":null}` to reset it, or send a grant object to replace it. The allow
list above is `{"repositoryAccess":{"accessToAll":false,"allowList":[12,34]}}`.
The corresponding deny list is
`{"repositoryAccess":{"accessToAll":false,"allowList":[],"denyList":[12,34]}}`.
Changes take effect on the next service request.

The CLI and API accept one mode per write. For existing stored grants with multiple rules,
a nonempty allow list restricts access even when `accessToAll` is true. Denied IDs always
lose access. For example, `{"accessToAll":true,"allowList":[4,5],"denyList":[5]}` allows
only repository 4. With no allowed IDs, a deny list grants all other repositories.

Upgrade the server before using the new CLI. Older servers treat an explicit null as an
omitted field. Clients that previously sent null to preserve a grant must now omit the field.
Mojito ignores unknown fields in stored grants. Upgrade all readers before using deny lists.

Use JWT authentication with the configured signing issuer and application audience. The service
token must have `type=app`, a `common_name`, and empty human subject, email and preferred username.
Mojito uses the service token's `common_name` as the exact username of an existing, enabled
account. It then loads the account's role and permissions from the database. A service JWT
takes precedence over a forwarded username, including after rollback. Deleting a scoped
account disables it and keeps its username reserved. Its username cannot be changed.

The role can look up a repository by name, push and reconcile source assets, and pull translations
synchronously, asynchronously or in parallel. It can also maintain virtual source assets and read
their translations. Translation edits, run tracking, branch owner and notifier assignments, and
MCP tools are outside the grant. The same operations apply to each grant mode.

Mojito authorizes submissions at the web service. Already accepted jobs can finish after a grant
changes. A token can poll its own push/pull status, including after a repository grant is removed.
Downloading a translation or a parallel export manifest also requires current access to the
exported asset's repository. The role cannot read task inputs.

#### Restore an ordinary role

As an administrator, specify the account's previous role explicitly. For example, if
`catalog-service` was previously an administrator, run

```sh
mojito user-update --username catalog-service --role ADMIN --repository-access null
```

The equivalent `PATCH /api/users/{userId}` body is

```json
{"authorities":[{"authority":"ROLE_ADMIN"}],"repositoryAccess":null}
```

This removes the grant and assigns the chosen role in one transaction. The same command repairs
an account whose role was already changed but whose old grant still causes HTTP 401. The next
request with the same service JWT uses the same account and the restored role.
Check `GET /api/users/me` with the service credential to verify the username and role.

Choose `USER`, `TRANSLATOR`, `PM`, or `ADMIN` according to the access the account should have.
Mojito does not infer the previous role. Resetting the grant alone keeps the current role.
You cannot reset a disabled account's grant.
