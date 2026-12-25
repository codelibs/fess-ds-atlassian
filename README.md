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
