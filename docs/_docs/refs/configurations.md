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

Under **Repository settings → Global translation locales**, administrators set the target locales for
repositories that inherit the global list. A repository skips its own source locale.
In **Repository settings → Translation locales**, choose **Override locale list** to supply
a complete replacement. An empty override gives that repository no translation targets.

The global list starts empty. Existing repositories keep their target lists as explicit
overrides on upgrade. New ordinary repositories inherit the global list unless given their
own targets. Managed glossary repositories keep their explicit targets.

In **Global repository settings**, **Save** commits edits to translation locales and generation
exclusions together. **Discard** resets both drafts. Each section keeps its own history.

To switch repositories to the saved list, choose **Apply to repositories…** in **Global translation locales**.
Select the repositories and review the target locales each will gain or lose. You can change
your selection before applying. Selected repositories then follow future global changes.
Applying an empty list removes their target locales. Save or discard any edits to the translation list first.

On the page where you edited a setting, open **View history** to see when it changed
and compare its previous and new values. **Restore previous values** previews the change.
Choose **Use these values** to put it in your draft, then save to apply it.
Restoring a repository setting to **Use global** makes it follow the current global list.

Use `GET` and `PUT /api/translation-locales` to read or save the global array of tags.
To save both global lists together, send `targetLocaleTags` and `generationExcludedLocaleTags`
to `PATCH /api/global-settings/repository-locales`. Omit a field to keep its saved value or
send `[]` to clear its list.
`GET /api/repositories/{id}/target-locales` returns the effective, global and override lists.
Send `{"overrideLocaleTags":null}` to `PUT /api/repositories/{id}/target-locales/override`
to inherit, or supply an array to replace the list. The original array PUT at
`/api/repositories/{id}/target-locales` still saves an explicit target list.

Administrators can also post `{"repositoryIds":[1,2]}` to `/api/translation-locales/apply`.
The selected repositories switch together. A missing, deleted, hidden or glossary repository,
or a locale that would lose its required parent, causes the whole selection to roll back.

### AI translation context

In **Settings → System → AI translation automation → Global translation settings**, choose the
**Default repository mode** and save. It starts at **Auto**. Repositories set to **Use global**
follow the saved mode and its prompt and related-string settings.

During a rolling upgrade, leave the global mode at Auto until all API servers and workers can
honor the new setting.

To choose a different policy for a repository, select it under **Settings → System → Repository
settings** and open **AI translation**. **Current settings** shows the effective prompt and related
strings. Automatic modes also show the latest assessment. These choices apply to manual,
scheduled and JSON configuration translations.

| Repository setting | Prompt and related strings used for translation |
| --- | --- |
| Auto | Use the most recent confident recommendation. Until there is one, use the global prompt and related strings. |
| Auto with a hint | Choose a prompt and context during setup. A confident assessment supplies the pair. An inconclusive assessment uses the hint. |
| Manual | Pin the chosen pair. Mojito skips automatic assessments for this repository. |

The first translation that needs an automatic choice checks the current sources and saves its
assessment before selecting the prompt and context. Small repositories can use a recommendation
as soon as at least two strings show consistent grouping. Until the first assessment is saved,
a repository with fewer than 20 translatable strings and no clear grouping uses its configured
fallback and is checked again on the next translation. Opening the settings or translation page only previews the choices.
Subsequent translations reuse the recorded result, including an inconclusive assessment.

Enable **Check repository translation modes daily** to refresh automatic choices at 03:30 UTC.
The daily refresh starts disabled. First-use checks run independently of that switch.
Each check reads current source extractions one asset at a
time. In a large or single catalog it looks for shared source paths, then first-dot key prefixes,
with groups of 2–31 strings. Across multiple small assets it can group strings by asset. A
completely ordered virtual document within the context budget can use the document prompt.
Mojito saves a recommendation when more than 95% of translatable strings support the same pair.
Envers records changes to the repository settings and assessment. A repeat of the same result
creates no new revision.

Administrators can set the mode at creation through `POST /api/repositories` or the CLI.
Omitting the mode makes the repository follow the global mode. For example, this repository
starts with a document hint.

```sh
mojito repo-create --name guide --locales fr --recommendation-mode AUTO_WITH_HINT \
  --translation-prompt TARGET_ONLY_DOCUMENT_V1 --related-strings ASSET
```

The admin endpoint `GET /api/repositories/{id}/translation-context` returns the configuration,
last assessment and effective pair. Use `PUT` on the same URL with
`{"recommendationMode":"INHERIT","overrideMode":null}` to inherit both the mode and related
strings. Explicit repository modes survive global changes.
Clients can still set a context-only override with
`{"overrideMode":"NONE"}` or clear them with `{"overrideMode":null}`.

The global context is stored in `ai_translate_automation_config.related_strings_type` and exposed as
`relatedStringsType` by the automation settings API. Repository overrides are stored as a JSON map in
`ai_translate_automation_config.related_strings_type_by_repository_id_json`, keyed by repository ID.
Migration `V130__AI_Translate_Repository_Context.sql` adds this nullable text column; existing rows
start with no overrides. The admin-only `GET` and `PUT /api/ai-translate/automation` expose it as
`relatedStringsTypeByRepositoryId`, for example `{"42":"ASSET","43":"ID_PREFIX"}`. Omitting the
field preserves saved choices for older clients. An empty map clears them.

Mojito initializes one automation settings row when the table is empty. Automation starts disabled
with a limit of 100 source strings per locale. Upgrades preserve the existing settings.

An explicit request choice takes precedence for that field and run. Omitting both fields uses
the repository's configured mode. Providing both bypasses first-use analysis.
An omitted, null, or blank `relatedStringsType` at `POST /api/proto-ai-translate` inherits the
repository default. Explicit `NONE` disables related-string context even if the repository has an
override. The AI Translate page starts with **Repository default**, and the CLI inherits it when
`--related-strings` is omitted. Both can explicitly select `NONE`, `USAGES`, `ID_PREFIX`, or `ASSET`.
Older clients that always send `USAGES` continue to request it explicitly.

- `USAGES`: other strings sharing source usage paths with the current string.
- `ID_PREFIX`: other strings whose ID shares the segment before the first dot.
- `ASSET`: online document mode can share aligned source and target strings from an ordinary or virtual asset. Text-unit mode, legacy Batch and single-output modes use source-only context.
- `NONE`: no related strings.

Choose **Text units (v1)** (`TARGET_ONLY_NEW`) for the original translation prompt and text-unit
JSON. **Document context (v1)** (`TARGET_ONLY_DOCUMENT_V1`) uses a document-aware prompt. Choose
the mode in AI Translate or pass its identifier to `--translate-type` on the CLI.

Admins can save the prompt under **Global translation settings**. In **Auto** it supplies the
fallback, in **Auto with a hint** it supplies the hint, and in **Manual** it supplies the prompt
for repositories following the global mode.
Run-specific choices take precedence. Each queued run retains its resolved mode.
The automation settings API accepts `defaultRecommendationMode` and `translateType`. Omitting
either field preserves its saved value.

V132 adds the nullable prompt column after V131. Earlier development builds reused
migration numbers, including V132 and V142. If you switched builds, compare the
recorded scripts and the actual schema before upgrading. Flyway repair updates
history without running replacement SQL. For example, a database that ran
`V142__Repository_Token_Task.sql` still needs the `user.repository_access` column.
Use a fresh schema for an upgrade rehearsal and build the application with
`mvn clean package` to clear obsolete migration resources.

Online `TARGET_ONLY_DOCUMENT_V1` requests using `ASSET` group selected units from the same asset and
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
automation settings saves. Context choices do not add repositories to automation or change locale
exclusions or source limits. Legacy Batch retains its source-only context and request grouping;
combining selected asset units in one online request is independent of provider Batch submission.


### Explicit virtual-asset context order

Virtual text-unit source updates accept an optional `contextPosition` integer. Supply nonnegative
positions for every unit when the asset has a meaningful reading order. Positions are independent
of translation identity. Omitting the field or sending `null` clears the position of a submitted
unit, including when editing its source. Supply its current position to keep it.
An incremental update (`POST`) leaves units outside the request and their positions intact.
A full replacement (`PUT`) removes units outside the request. Input-array order and database IDs
never establish reading order.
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
