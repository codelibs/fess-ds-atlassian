JIRA/Confluence Data Store for Fess
[![Java CI with Maven](https://github.com/codelibs/fess-ds-atlassian/actions/workflows/maven.yml/badge.svg)](https://github.com/codelibs/fess-ds-atlassian/actions/workflows/maven.yml)
==========================

## Overview

JIRA/Confluence Data Store is an extension for Fess Data Store Crawling.

## Installation

Install it from the Fess admin UI, under System > Plugin, or place the jar
manually:

1. Download `fess-ds-atlassian-X.X.X.jar` from the
   [CodeLibs repository](https://maven.codelibs.org/release/org/codelibs/fess/fess-ds-atlassian/)
   (15.7.0 and earlier are on
   [Maven Central](https://repo1.maven.org/maven2/org/codelibs/fess/fess-ds-atlassian/)).
2. Copy it to `$FESS_HOME/app/WEB-INF/plugin` (`/usr/share/fess/app/WEB-INF/plugin`
   for a package install).
3. Restart Fess.

## Getting Started

### Parameters

```
home=...
deployment=cloud
auth_type=...
oauth2.client_id=...
oauth2.client_secret=...
oauth2.access_token=...
oauth2.refresh_token=...
```

| Key | Value |
| --- | --- |
| home | URL of the Atlassian application(JIRA/Confluence) |
| deployment | `cloud` or `datacenter` (Optional; detected from `home`, a `.atlassian.net` host being `cloud`) |
| auth_type | `oauth`(OAuth 1.0a authentication), `oauth2`(OAuth 2.0 authentication), `basic`(Basic authentication), or `pat`(personal access token, Data Center) |
| oauth.consumer\_key | Consumer key for OAuth 1.0a (Usually `OauthKey`) |
| oauth.private\_key | Private key for OAuth 1.0a |
| oauth.secret | Verification code for OAuth 1.0a |
| oauth.access\_token | Access token for OAuth 1.0a |
| oauth2.client\_id | Client ID for OAuth 2.0 |
| oauth2.client\_secret | Client secret for OAuth 2.0 |
| oauth2.access\_token | Access token for OAuth 2.0 |
| oauth2.refresh\_token | Refresh token for OAuth 2.0 (Optional) |
| oauth2.token\_url | Token URL for OAuth 2.0 (Optional, has default) |
| basic.username | Username of Atlassian account for Basic authentication |
| basic.password | Password of Atlassian account for Basic authentication |
| pat.token | Personal access token for `pat` authentication |
| jira.jql | [JQL](https://confluence.atlassian.com/jirasoftwarecloud/advanced-searching-764478330.html) for advanced search (JIRA only) (Optional) |

`oauth`, `oauth2`, `basic`, or `pat` parameters are required.

With OAuth 2.0, `ConfluenceDataStore` on Confluence Cloud needs the scope `search:confluence`.

### Scripts

#### JiraDataStore

```
url=issue.view_url
title=issue.summary
content=issue.description + issue.comments
last_modified=issue.last_modified
```

| Key | Value |
| --- | --- |
| issue.view\_url | URL of the issue. |
| issue.summary | Summary of the issue. |
| issue.description | Description of the issue. |
| issue.comments | Comments of the issue. |
| issue.last\_modified | Last modified date of the issue. |
| issue.roles | Roles of those who may read the issue. See [Jira permissions](#jira-permissions-experimental). |

#### ConfluenceDataStore

```
url=content.view_url
title=content.title
content=content.body + content.comments
last_modified=content.last_modified
```

| Key | Value |
| --- | --- |
| content.view\_url | URL of the content page. |
| content.title | Title of the content page. |
| content.body | Body of the content page. |
| content.comments | Comments of the content page. |
| content.last\_modified | Last modified date of the content. |
| content.roles | Roles of those who may read the content (Cloud). See [Confluence permissions](#confluence-permissions-experimental). |

### Jira permissions (Experimental)

`JiraDataStore` can give each document the permissions of its issue. It does so when a script refers
to `issue.roles`; there is no parameter to switch it on.

```
user_name=email
default_permissions={role}admin
public_permissions={role}guest
```

```
role=issue.roles
```

| Parameter | Description |
| --- | --- |
| user_name | What a Fess user is called. Required. Cloud: `email` or `account_id`. Data Center: `username` or `email`. |
| default_permissions | Permissions added to every document, such as `{role}admin`. |
| public_permissions | Permissions added to the documents which anyone, including anonymous users, may browse. |
| max_permissions | The most users and groups an issue with a security level may have (Cloud). Default `1000`. |

`issue.roles` holds those who have **Browse Projects** in the permission scheme of the project:

| Holder | Becomes |
| --- | --- |
| group | the group |
| user, project lead, reporter, current assignee | the user |
| project role | the users and groups of the role in the project |
| application access | the groups of the application, or of every application for "any logged in user" |
| anyone | `public_permissions` |
| custom field, service project customer (portal) | nothing |

`default_permissions` and the **Permissions** field of the data config are added to them.
**Remove `{role}guest` from the Permissions field.** A new data config has it by default, and it makes
every issue searchable by everyone.

Group names are used as they are in Jira, so Fess users need groups of the same names (from LDAP or an
SSO provider, for example). Atlassian Cloud often hides email addresses. With `user_name=email`, a user
whose address cannot be read is left out and logged; `account_id` does not depend on it.

Requirements:

- The crawl user needs the **Administer Jira** global permission, and needs to be able to browse the
  issues. With OAuth 2.0, the scopes `read:jira-work`, `read:jira-user` and `manage:jira-configuration`
  are needed. When the permissions cannot be read, the crawl fails before anything is stored.

On Cloud, an issue with a security level may be read by those who both may browse the project and are
in the level. The document gets the groups which are named by both, and the users who are in both once
the groups are expanded to their members; `public_permissions` is added only when anyone may do both.
`default_permissions` and the Permissions field are added as for any issue. An issue with more than
`max_permissions` users and groups, or whose level is hidden from the crawl user, counts as one whose
permissions cannot be read.

What is not indexed, and is removed if an earlier crawl indexed it:

- On Data Center, issues which have a security level.
- Issues of team-managed (next-gen) projects, whose permissions cannot be read. Each project is logged
  once.
- Issues which nobody may read, when `default_permissions` and the Permissions field are empty.

When the permissions of a project or of an issue cannot be read, its documents get only
`default_permissions`, and are not indexed if it is empty.
This applies when Jira refuses or answers with something unexpected, such as 403 or 404. A failure which
may not happen again (a network error, 401, 408, 429 or 5xx after the retries) fails the crawl, and so
does a listing of issues, group members or security level members which ends before all of it was read, so that no document is removed for it.

Comments which are restricted to a group or role, and internal comments of service projects, are not
included in `issue.comments`. On Data Center, a comment of a service project is included only when it
is marked as public.

The stale document sweep also removes expired documents (`keep_expires_docs=false`) unless the
parameter is set. Permissions are those at the time of the crawl, so crawl regularly to apply changes.

### Confluence permissions (Experimental)

On Confluence Cloud, `ConfluenceDataStore` can give each document the view permissions of its page or
blog post. It does so when a script refers to `content.roles`; there is no parameter to switch it on.
Confluence Data Center is not supported: a crawl whose script uses `content.roles` fails.

```
user_name=email
default_permissions={role}admin
```

```
role=content.roles
```

`user_name` (required, `email` or `account_id`), `default_permissions` and `max_permissions` are the
same as for [Jira](#jira-permissions-experimental), and so are the handling of group names, of hidden
email addresses and of the **Permissions** field of the data config. **Remove `{role}guest` from that
field**, or every content is searchable by everyone.

A content may be read by those who may view its space and who are named by every view restriction which
applies to it: its own and, for a page, those of every page, folder, whiteboard and database above it.
A view restriction names those who may view and those who may edit; an edit restriction alone does not
narrow who may view. A blog post inherits none. With one layer, the document gets its users and groups. With several, it gets
the groups which are named by all of them, and the users who are in all of them once the groups are
expanded to their members. `default_permissions` and the Permissions field are added.

Only users and groups with the space permission to view are read. Access given to anything else, such as
a space role or a class of users (all licensed users, anonymous users), grants nothing, so
`public_permissions` is not used.

When a layer cannot be read, for example below an embed (Smart Link), the document gets only
`default_permissions`. The same applies to a restricted content with more than `max_permissions` users
and groups. A content with no roles is not indexed, and is removed if an earlier crawl indexed it. The
crawl fails when a list of contents, restrictions, ancestors, space permissions or group members is cut
short, and when reading a permission fails in a way which may not happen again (a network error, 401,
408, 429 or 5xx after the retries), so that no document is removed for it.

With `content.roles`, `content.body` and `content.comments` are made from the storage format instead of
the rendered page, so the text which macros such as *Include Page* and *Excerpt Include* take from other
content is not indexed. Comments cannot be restricted on their own, so all of them are included.

The crawl user needs to be able to view the spaces and the content to be indexed. With OAuth 2.0, the
following scopes are needed in addition to `search:confluence`: `read:space:confluence`,
`read:page:confluence`, `read:content.metadata:confluence`, `read:folder:confluence`,
`read:whiteboard:confluence`, `read:database:confluence`, `read:confluence-groups` and
`read:confluence-user`. When the permissions cannot be read, the crawl fails before anything is stored.

The stale document sweep also removes expired documents (`keep_expires_docs=false`) unless the
parameter is set. Permissions are those at the time of the crawl, so crawl regularly to apply changes.
