---
layout: doc
title:  "Configurations"
date:   2016-02-17 15:25:25 -0800
categories: refs
permalink: /docs/refs/configurations/
---
## Configuration Location

{{ site.mojito_green }} configuration loaded from the following files in order:

    classpath:/application.properties                    # default config
    /usr/local/etc/mojito/cli/application.properties     # override config for mojito cli
    /usr/local/etc/mojito/webapp/application.properties  # override config for mojito webapp

To override default configurations of {{ site.mojito_green }}, add them in

    /usr/local/etc/mojito/cli/application.properties     # for mojito cli
    /usr/local/etc/mojito/webapp/application.properties  # for mojito webapp

If you want to use different path to store the override configuration, you can specify the following extra parameter when you start {{ site.mojito_green }} server and when you run {{ site.mojito_green }} CLI.  For example,

    -Dspring.config.location=file:/${YOUR_PATH}/application.properties


## REST client recovery

The Java CLI retries failed API GETs for HTTP 429, 502, 503 and 504, and temporary
connection or interrupted-download failures. Each GET has one 180-second retry
window, including time spent in requests, and at most 20 attempts. Backoff grows
from 1–2 seconds to 10–20 seconds with jitter. `Retry-After` seconds and HTTP dates
are honored; a delay beyond the remaining budget stops the request. The final
error and response body are preserved. Authentication, validation, malformed JSON
and other HTTP errors are not retried by this policy.

No new attempt starts after the retry window. This is not a hard deadline for a
download already in progress: GET connection-pool waits, connections and TLS
handshakes have 10-second timeouts, and GET response inactivity has a 30-second
timeout. Polling and output downloads keep the existing task ID. Writes do not
use this policy; the legacy synchronous pull command retains its separate retry
behavior. Avoid wrapping a whole publication job in `mojito retry`: replaying a
job can repeat uploads, task creation and publication after a lost response.

The generated installer uses curl's bounded download retries and an initial
0–2-second jitter. It validates a temporary JAR with `java -jar ... --version`
before atomically replacing the installed JAR. Failed downloads and invalid JARs
leave the previous JAR intact. The download allows eight retries within 150
seconds, with a 30-second limit per attempt (at most 182 seconds including the
initial jitter); validation runs separately. Connection resets or partial
transfers that curl cannot retry fail safely and can be installed again later.

## Database Configuration

The default database configuration of {{ site.mojito_green }} is in-memory HSQL database.

    flyway.enabled=false
    spring.jpa.database=HSQL
    spring.jpa.database-platform=org.hibernate.dialect.HSQLDialect
    spring.jpa.hibernate.ddl-auto=update
    spring.datasource.initialize=true
    spring.datasource.data=classpath:/db/hsql/data.sql


You can override the database configuration with MySQL.

[Install MySQL 5.7](http://dev.mysql.com/doc/refman/5.7/en/installing.html) and then create a database for {{ site.mojito_green }} 
(with Brew: `brew install mysql@5.7`). 

Connect to MySQL DB as root user

    mysql -u root

Create user `${DB_USERNAME}` with `${DB_PASSWORD}`

    mysql> CREATE USER '${DB_USERNAME}'@'localhost' IDENTIFIED BY '${DB_PASSWORD}';

Create database `${DB_NAME}` and give `${DB_USERNAME}` full access to the database

    mysql> CREATE DATABASE IF NOT EXISTS ${DB_NAME} CHARACTER SET 'utf8mb4' COLLATE 'utf8mb4_bin';
    mysql> GRANT ALL ON ${DB_NAME}.* TO '${DB_USERNAME}'@'localhost' IDENTIFIED BY '${DB_PASSWORD}';
    mysql> FLUSH PRIVILEGES;

Configure {{ site.mojito_green }} to use MySQL. When using MySQL, Flyway must be turned on.

    flyway.enabled=true
    l10n.flyway.clean=false
    spring.jpa.database=MYSQL
    spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect
    spring.jpa.hibernate.ddl-auto=none
    spring.datasource.url=jdbc:mysql://localhost:3306/${DB_NAME}?characterEncoding=UTF-8&useUnicode=true
    spring.datasource.username=${DB_USERNAME}
    spring.datasource.password=${DB_PASSWORD}
    spring.datasource.driverClassName=com.mysql.cj.jdbc.Driver
    spring.datasource.testOnBorrow=true
    spring.datasource.validationQuery=SELECT 1
    
    l10n.org.quartz.jobStore.useProperties=true
    l10n.org.quartz.scheduler.instanceId=AUTO
    l10n.org.quartz.jobStore.isClustered=true
    l10n.org.quartz.threadPool.threadCount=10
    l10n.org.quartz.jobStore.class=org.quartz.impl.jdbcjobstore.JobStoreTX
    l10n.org.quartz.jobStore.driverDelegateClass=org.quartz.impl.jdbcjobstore.StdJDBCDelegate
    l10n.org.quartz.jobStore.dataSource=myDS
    l10n.org.quartz.dataSource.myDS.driver=com.mysql.cj.jdbc.Driver
    l10n.org.quartz.dataSource.myDS.URL=jdbc:mysql://localhost:3306/${DB_NAME}?characterEncoding=UTF-8&useUnicode=true
    l10n.org.quartz.dataSource.myDS.user=${DB_USERNAME}
    l10n.org.quartz.dataSource.myDS.password=${DB_PASSWORD}
    l10n.org.quartz.dataSource.myDS.maxConnections=12
    l10n.org.quartz.dataSource.myDS.validationQuery=select 1


Note that `utf8mb4` setup has been tested on MySQL `5.7`. The server will probably needs some configuration too, for
example by editing `my.cnf` (if installed with brew: `/usr/local/etc/my.cnf`) with something like:

    [client]
    default-character-set = utf8mb4

    [mysqld]
    character-set-server = utf8mb4

Depending on the file size that will be processed, it might be required to increase the max allowed package size
    
    [mysqld]
    max_allowed_packet = 256M
    

If using a older version of MySQL, there is a [known issue](https://github.com/box/mojito/issues/120) when creating the schema. One workaround is to use `utf8`
instead `utf8mb4` but it has its limitation in term of character support.


## Server Configuration

The default server configuration of {{ site.mojito_green }} to run on port 8080.

	server.port=8080

### Translation locales

Administrators configure the shared target locale list under **System Settings → Translation
locales**. In **Repository settings → Translation locales**, choose **Use global locales** or
**Override locale list**. An override replaces the entire global list; it does not add to it.
An empty override means no translation targets. Each repository's source locale is omitted
from the inherited list.

On the global page, open **Repositories** and select repositories individually or use **Select all**.
**Select all** adds the visible results; clear the search filter to select every eligible repository.
**Clear** inside the dropdown empties the entire selection. Apply the saved global list to replace
the selected repositories' overrides and switch them to inheritance, including future global
changes. Save or discard any edits to the global list before applying it.
Glossary backing repositories are excluded because their locale lists are managed by glossaries.
Applying an empty global list leaves the selected repositories with no target locales.

Global edits update the actual membership of inheriting repositories. Retained locale IDs,
locale-parent relationships and partial-translation requirements are preserved. New targets
inherit from the source and require full translation. A save that would remove a parent still
needed by a retained child fails atomically, leaving the global list and repository lists intact.
Membership changes also mark the AI translation automation configuration as changed, so the next
sweep reconsiders repositories previously recorded as having no remaining work.

Use `GET`/`PUT /api/translation-locales` for the global array.
`GET /api/repositories/{id}/target-locales` returns `sourceLocaleTag`, effective `targetLocaleTags`,
`globalLocaleTags` and `overrideLocaleTags`. Send `{"overrideLocaleTags":null}` to
`PUT /api/repositories/{id}/target-locales/override` to inherit, or send a complete array in that
property to override. Omitting the property is rejected. The original array endpoint,
`PUT /api/repositories/{id}/target-locales`, remains supported and selects an explicit override.

Administrators can also use `POST /api/translation-locales/apply` with a nonempty
`{"repositoryIds":[1,2]}` selection. The response contains the applied `repositoryIds` and saved
`globalLocaleTags`. IDs are deduplicated; deleted, hidden, missing, or glossary backing repositories
are rejected. Every selected repository is validated before any update, and a failure rolls back
the batch. This operation uses the saved global list without changing it.

The global list starts empty. Migration V133 preserves existing repositories' lists as explicit
overrides; it does not enroll them in the new default. New ordinary repositories inherit unless
created with explicit locales. Managed glossary repositories retain explicit membership.
Choose a global list before switching existing repositories to inheritance. File-generation
exclusions are a separate setting and do not remove translation or review access.

Repository settings and global translation locales use a persistent **Save changes** /
**Discard changes** bar. The repository Save applies translation
locales, translation context, file-generation exclusions, and the integrity checker selection together. If any section is invalid, none
of the changes are saved. Applying the saved global list to selected repositories remains a
separate action.

**View history** opens a modal showing the editor, time, and before/after values for changes made through these settings
APIs, including global changes inherited by repositories and bulk adoption. Recording starts with
V135; earlier changes, deployment property edits, and legacy CLI locale edits are not included.
Unchanged saves and failed operations do not add history. History is admin-only.

Choose **Restore previous values** to preview restoring the fields changed by an event against
your current draft. **Use these values** loads the proposed values into the form; **Save changes**
applies them and records a new history entry. Other draft fields are preserved. Restoring inheritance
uses the current default; restoring a list changed by a global default creates an explicit repository
override instead, as explained in the preview. Restore bulk changes from the affected repositories'
histories. Re-adding removed locales uses default parent and full-translation requirements; older
locale-specific requirements are not captured in this history.

Use `GET`/`PUT /api/repositories/{id}/settings` for all repository sections together. The PUT body
requires `targetLocaleTags`, `contextMode`, and `generationExcludedLocaleTags`; each accepts null
to inherit its default. An optional `integrityCheckers` object with `configurationId` selects a named
integrity configuration; a null ID restores the repository-specific checker rules. Omitting this
object leaves the current selection unchanged. History is available at `/api/repositories/{id}/settings/history` and
`/api/translation-locales/history`. Responses contain `items` and `nextBeforeId`; pass the latter
as `?beforeId=` for the next 20 older events. Global generation history is available at
`/api/generation-excluded-locales/history`.

### Named integrity checker configurations

Administrators can create reusable configurations under **System settings → Integrity checker
configurations**, with names such as `python-monorepo` or `formatjs-monorepo`. Each configuration
contains asset-extension/checker pairs. A repository selects one under **Repository settings →
Integrity checkers**, using the same Save action as its other settings.

The selection stays linked: editing the configuration updates the checks used by every repository
that selects it. The editor lists affected repositories before saving. A configuration replaces the
entire checker map, so extensions absent from it have no configured checks. Existing repository-specific
rules remain saved and become active again when **Repository-specific checkers** is selected.
There is no single global default and no automatic assignment of existing repositories.

Matching retains the existing case-sensitive last-extension behavior. Use `json`, not `.json` or
`*.json`; a path ending in `.mf2.json` also matches `json`. An empty extension matches extensionless
assets. Changes affect subsequent checks, not existing translation statuses or a running import's
already-resolved checker set. See [Integrity checkers](../guides/009-integrity-checkers.md) for the
checks and their save/import behavior.

The global editor provides history, diffs, and restoration into its draft. Saving a restored
configuration affects all currently linked repositories. Repository history records assignment and
effective-rule changes; restoring an assignment uses its current rules, while shared rule changes
are restored from the named configuration's history.

`GET /api/integrity-checker-configurations` returns configurations and available checker types.
Create with `POST` to that path, or update with `PUT /api/integrity-checker-configurations/{id}`,
using `{"name":"web-catalogs","rules":[{"assetExtension":"json","integrityCheckerType":"FORMATJS"}]}`.
History is at `/{id}/history` under the same path. Repository selection, saved local rules, and
effective rules are available at `GET /api/repositories/{id}/integrity-checkers`. These settings
endpoints are admin-only. Configurations can be renamed or edited; deletion is not exposed.

### AI translation context

AI Translate uses `USAGES` for every repository by default. Configure repository overrides under
**Settings → System → Repository settings → Translation context**. Select a
repository, choose its mode, and save changes. Saved choices apply immediately to subsequent
requests, including repositories outside the automation scope, without restarting the application.

The choices are stored in the database as a JSON map in
`ai_translate_automation_config.related_strings_type_by_repository_id_json`, keyed by repository ID.
Migration `V130__AI_Translate_Repository_Context.sql` adds this nullable text column; existing rows
start with no overrides. The admin-only `GET` and `PUT` endpoint
`/api/repositories/{id}/translation-context` reads and updates one repository's choice. Send
`{"overrideMode":"ASSET"}` to set it or `{"overrideMode":null}` to restore the server default;
omitting `overrideMode` is rejected. Responses include the saved override, fallback mode and origin,
and effective mode and origin. **Use server default** and explicit `NONE` are distinct choices.

The automation API still returns `relatedStringsTypeByRepositoryId` for compatibility, but automation
updates must omit it or send the unchanged map. A differing map returns HTTP 409; reload and use
Repository settings to change context. Other repositories' choices remain untouched by a repository
save. V132 seeds disabled automation defaults only when no configuration exists, so repository and
automation saves can lock the same row safely. Apply it with the matching backend release. Complete
the backend rollout before editing settings; older backend instances do not use the shared lock or
reject stale context-map writes.

Deployment configuration can also provide fallback defaults by repository name. These only apply
when no database override is saved and require an application restart to change:

```properties
l10n.ai-translate.related-strings-type-by-repository[repository-a]=ASSET
l10n.ai-translate.related-strings-type-by-repository[repository-b]=ID_PREFIX
```

Names match exactly, including case; use bracket notation to preserve punctuation in repository
names. No mappings are configured by default. Invalid or blank modes fail configuration binding.

The resolution order is an explicit request choice, then the saved database override, then the
deployment mapping, then `USAGES`.
An omitted, null, or blank `relatedStringsType` at `POST /api/proto-ai-translate` inherits the
repository default. Explicit `NONE` disables related-string context even if the repository has an
override. The AI Translate page starts with **Repository default**, and the CLI inherits it when
`--related-strings` is omitted. Both can explicitly select `NONE`, `USAGES`, `ID_PREFIX`, or `ASSET`.
Older clients that always send `USAGES` continue to request it explicitly.

The normal generation mode is `TRANSLATE`. Historical `TARGET_ONLY_NEW` requests and queued
jobs remain supported as an alias; new requests and defaults use `TRANSLATE`. This name describes
the generation contract, not which existing translations may be changed. Status filters select
the requested units separately. Historical run records retain their original mode name.
Upgrade workers and the backend before clients start sending the new canonical name.

- `USAGES`: other strings sharing source usage paths with the current string.
- `ID_PREFIX`: other strings whose ID shares the segment before the first dot.
- `ASSET`: shared aligned source/target context for any ordinary or virtual asset in online `TRANSLATE`; source-only context for legacy Batch and single-output modes.
- `NONE`: no related strings.

Online `TRANSLATE` requests using `ASSET` group selected units from the same asset and
current extraction, with aligned current target translations. Ordinary assets use the selected
branch; branchless and virtual assets use their current asset extraction. No raw file or specific
format is required. Only the selected IDs may be translated or imported.

Small assets supply all source/target units, even when no reading order is known. Verified MDX
templates and complete unique `contextPosition` values supply asset order. Current branch usage
references supply separate source-file scopes and line/column positions. If full context exceeds
the 32,768-byte serialized JSON limit, requests prioritize shared files and nearby positioned
units, or selected text alone when no relevant location is available. Missing inventory is marked
`unavailable`, with unknown counts of `-1`; partial context identifies omitted unit counts. No
alphabetical prefix is substituted as document context. At most 64 selected units share a request.
These limits apply to input JSON, not the complete model context or generated output. Screenshot,
source-rule and plural-guidance boundaries can still split requests. Imported modules remain
separate assets.

Source-only context modes stay within the merged asset extraction, never another asset or repository,
and exclude the current string. Context contains source text and comments. Their existing budget is
10,000 characters per source string, counting source text, comments, and an estimated 30 characters
of JSON overhead per related string. Selection stops before the first entry that would exceed the
budget; a large asset is therefore represented by a bounded subset. This is an approximate context
budget, not an exact serialized-byte or token limit.

Scheduled automation and its **Run now** action apply the same repository defaults. The resolved
mode is captured in the queued task and run history; configuration changes do not rewrite already
queued tasks. Saving the page makes included repositories eligible for reconsideration, like other
automation settings saves. Changing only the deployment mapping does not reset the existing
no-recent-changes check. Context choices do not add repositories to automation or change locale
exclusions or source limits. Legacy Batch retains its source-only context and request grouping;
combining selected asset units in one online request is independent of provider Batch submission.


### Explicit virtual-asset context order

Virtual text-unit source updates accept an optional `contextPosition` integer. Supply nonnegative
positions for every unit when the asset has a meaningful reading order. Positions are metadata;
they do not change translation identity. Both incremental updates and full replacement preserve
an omitted position for the existing unit with the same name, including after a source edit.
An explicit `null` clears it. Insertions and moves must explicitly supply their current positions;
input-array order and database IDs never establish reading order. Removed units lose their metadata.
The source and localized virtual-asset reads return the saved position. A complete set of unique
positions can guide shared translation context; missing or duplicate positions mean order is unknown.
Migration `V131__Asset_Text_Unit_Context_Position.sql` adds nullable storage without inventing
positions for existing assets.


### Project Request Configuration

The project request configuration is for the offline translation requests.  These settings define where {{ site.mojito_green }} stores xliff files.

By default, {{ site.mojito_green }} uses local file system to manage xliff files.

    l10n.dropExporter.type=FILE_SYSTEM
    l10n.fileSystemDropExporter.basePath=(Java system property for java.io.tmpdir)/fileSystemDropExporter

Let's say that `java.io.tmpdir` is `/tmp`.  When you create a new project request for a repository, {{ site.mojito_green }} generates the following directories.

    /tmp/fileSystemDropExporter/<repository name>/<project name>
        |-> Imported Files
        |-> Localized Files
        |-> Queries
        |-> Quotes
        |-> Source Files
            |-> fr-FR_mm-dd-yy.xliff
            |-> ja-JP_mm-dd-yy.xliff

{{ site.mojito_green }} exports xliff files in `Source Files` directory.  You should give them to the translators to translate.

When translators are done, translated xliff files should be put in the `Localized Files` directory.  {{ site.mojito_green }} imports xliff files from this directory.

### Database Authentication

The default user authentication setting in {{ site.mojito_green }} is to use database.  User information is stored in database.  {{ site.mojito_green }} initially is set up with one default user `admin/ChangeMe`.  You can override the default user settings.  These values are only respected on initial bootstrapping.

    l10n.security.authenticationType=DATABASE
    l10n.bootstrap.defaultUser.username=admin
    l10n.bootstrap.defaultUser.password=ChangeMe

With database authentication, {{ site.mojito_green }} users can be added, updated (with new password) and deleted using {{ site.mojito_green }} CLI.

    # add user - enter password when promted
    mojito user-create  --username ${USERNAME} --password --surname ${SURNAME} --given-name ${GIVEN_NAME} --common-name ${COMMON_NAME}

    # update password - enter password when promted
    mojito user-update --username ${USERNAME} --password

    # delete user
    mojito user-delete --username ${USERNAME}   


### LDAP Authentication

You can override the user authentication setting to use an external LDAP server. The server and port should be included in `l10n.security.ldap.url`.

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


## CLI Configuration

The default CLI configuration of {{ site.mojito_green }} is to connect to [http://localhost:8080](http://localhost:8080) with admin user.

    l10n.resttemplate.host=localhost
    l10n.resttemplate.port=8080
    l10n.resttemplate.scheme=http
    l10n.resttemplate.authentication.credentialProvider=CONFIG
    l10n.resttemplate.authentication.username=admin
    l10n.resttemplate.authentication.password=ChangeMe

If you want to authenticate the user running CLI on command-line, set the following configuration to prompt the user for the password.

    l10n.resttemplate.authentication.credentialProvider=CONSOLE

Please note that the the username defaults to the current user (Java system property for user.name) running the CLI instead of `admin`.  Before updating this configuration, it is strongly recommended to add usernames of users that would run the CLI as described in [Database Authentication]({{ site.url }}/docs/refs/configurations/#database-authentication).

You can override Java system property for user.name with `-Duser.name=admin`.  For example, to run {{ site.mojito_green }} CLI as `admin` user, enter the following:

    java -Duser.name=admin -jar mojito-cli-<version>.jar <cli-commands>

### CLI Stateless Auth (MSAL)

The CLI can authenticate with Azure AD using MSAL in a stateless mode. Choose one of the providers and set the corresponding properties.

Common flags:

```
l10n.resttemplate.authentication-mode=STATELESS
# OR legacy: l10n.resttemplate.authentication-mode=STATEFUL
```

Providers and properties:

- MSAL_DEVICE_CODE (interactive on the terminal)
  - `l10n.resttemplate.stateless.provider=MSAL_DEVICE_CODE`
  - `l10n.resttemplate.stateless.msal.authority=https://login.microsoftonline.com/<tenant-id>`
  - `l10n.resttemplate.stateless.msal.client-id=<expose-api-client-id>`
  - `l10n.resttemplate.stateless.msal.scopes=api://<audience>/<scope>`

- MSAL_BROWSER_CODE (interactive via system browser)
  - `l10n.resttemplate.stateless.provider=MSAL_BROWSER_CODE`
  - same properties as device code

- MSAL_CLIENT_CREDENTIALS (non-interactive; application permissions)
  - `l10n.resttemplate.stateless.provider=MSAL_CLIENT_CREDENTIALS`
  - `l10n.resttemplate.stateless.msal.authority=https://login.microsoftonline.com/<tenant-id>`
  - `l10n.resttemplate.stateless.msal.client-id=<application-client-id>`
  - `l10n.resttemplate.stateless.msal.client-secret=<client-credential-client-secret-id>`
  - `l10n.resttemplate.stateless.msal.scopes=<Application ID URI>/.default`

### CLI Header Auth (e.g., Cloudflare Access)

Configure the CLI to attach static headers (such as Cloudflare Access credentials) to each request
instead of performing the legacy form login or MSAL flows.

```
l10n.resttemplate.authentication-mode=HEADER
l10n.resttemplate.header.headers.CF-Access-Client-Id=<client-id>
l10n.resttemplate.header.headers.CF-Access-Client-Secret=<client-secret>
```

Add additional headers as needed by appending more `headers.<Name>=<value>` properties. Values can
also be provided through environment variables using Spring Boot's relaxed binding, for example
`L10N_RESTTEMPLATE_HEADER_HEADERS_CF-ACCESS-CLIENT-SECRET`.
