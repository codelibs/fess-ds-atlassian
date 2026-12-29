/*
 * Copyright 2012-2025 CodeLibs Project and the Others.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
 * either express or implied. See the License for the specific language
 * governing permissions and limitations under the License.
 */
package org.codelibs.fess.ds.atlassian;

import static org.codelibs.fess.ds.atlassian.MockAtlassianServer.json;
import static org.codelibs.fess.ds.atlassian.MockAtlassianServer.status;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.codelibs.fess.app.service.FailureUrlService;
import org.codelibs.fess.crawler.filter.UrlFilter;
import org.codelibs.fess.ds.callback.IndexUpdateCallback;
import org.codelibs.fess.entity.DataStoreParams;
import org.codelibs.fess.exception.DataStoreException;
import org.codelibs.fess.helper.CrawlerStatsHelper;
import org.codelibs.fess.helper.CrawlingInfoHelper;
import org.codelibs.fess.helper.PermissionHelper;
import org.codelibs.fess.helper.SystemHelper;
import org.codelibs.fess.opensearch.config.exentity.CrawlingConfig;
import org.codelibs.fess.opensearch.config.exentity.DataConfig;
import org.codelibs.fess.opensearch.config.exentity.FailureUrl;
import org.codelibs.fess.script.ScriptEngineFactory;
import org.codelibs.fess.util.ComponentUtil;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.codelibs.fesen.opensearch.index.query.QueryBuilder;

public class JiraPermissionSyncTest extends UnitDsTestCase {

    private static final String SCRIPT = "url=issue.view_url\ncontent=issue.comments\nrole=issue.roles";

    private final List<Map<String, Object>> stored = new ArrayList<>();

    private final List<String> deleted = new ArrayList<>();

    private DataStoreParams lastParams;

    private MockAtlassianServer server;

    @Override
    protected boolean isSuppressTestCaseTransaction() {
        return true;
    }

    @Override
    public void setUp(final TestInfo testInfo) throws Exception {
        super.setUp(testInfo);
        server = new MockAtlassianServer().start();

        final SystemHelper helper = new SystemHelper();
        ComponentUtil.register(helper, "systemHelper");
        ComponentUtil.register(new PermissionHelper() {
            {
                this.systemHelper = helper;
            }
        }, "permissionHelper");
        final CrawlerStatsHelper crawlerStatsHelper = new CrawlerStatsHelper();
        crawlerStatsHelper.init();
        ComponentUtil.register(crawlerStatsHelper, "crawlerStatsHelper");
        ComponentUtil.register(new CrawlingInfoHelper() {
            @Override
            public Date getDocumentExpires(final CrawlingConfig config) {
                return null;
            }
        }, "crawlingInfoHelper");
        ComponentUtil.register(new FailureUrlService() {
            @Override
            public FailureUrl store(final CrawlingConfig crawlingConfig, final String errorName, final String url, final Throwable e) {
                return null;
            }
        }, FailureUrlService.class.getCanonicalName());
        ComponentUtil.register(new UrlFilter() {
            @Override
            public void init(final String sessionId) {
            }

            @Override
            public boolean match(final String url) {
                return true;
            }

            @Override
            public void addInclude(final String urlPattern) {
            }

            @Override
            public void addExclude(final String urlPattern) {
            }

            @Override
            public void processUrl(final String url) {
            }

            @Override
            public void clear() {
            }
        }, UrlFilter.class.getCanonicalName());
        final ScriptEngineFactory scriptEngineFactory = new ScriptEngineFactory();
        scriptEngineFactory.add("groovy", (template, resultMap) -> {
            Object value = resultMap;
            for (final String part : template.split("\\.")) {
                if (!(value instanceof Map)) {
                    return null;
                }
                value = ((Map<?, ?>) value).get(part);
            }
            return value;
        });
        ComponentUtil.register(scriptEngineFactory, "scriptEngineFactory");
    }

    @Override
    public void tearDown(final TestInfo testInfo) throws Exception {
        server.close();
        super.tearDown(testInfo);
    }

    // ===== Cloud =====

    @Test
    public void test_every_supported_holder_becomes_a_role() {
        cloudProject("classic", grant("anyone", null), grant("group", "devs", "gid-devs"), grant("user", "acc-u"),
                grant("projectRole", "10"), grant("applicationRole", "jira-software"), grant("projectLead", null), grant("reporter", null),
                grant("assignee", null), grant("userCustomField", "customfield_1"), grant("groupCustomField", "customfield_2"),
                grant("sd.customer.portal.only", null));
        cloudIssues(cloudIssue("1", "ABC-1",
                "\"reporter\":" + account("acc-rep", "rep@example.com") + ",\"assignee\":" + account("acc-asn", "asn@example.com")));
        crawl("public_permissions={role}guest\ndefault_permissions={role}auditor", SCRIPT);

        Assertions.assertEquals(
                sorted(group("devs"), group("role-group"), group("software-users"), user("u@example.com"), user("actor@example.com"),
                        user("lead@example.com"), user("rep@example.com"), user("asn@example.com"), "Rguest", "Rauditor"),
                sorted(roles(0)));
    }

    @Test
    public void test_only_browse_grants_count_and_no_public_role_without_anyone() {
        cloudProject("classic", grant("group", "devs", "gid-devs"),
                "{\"permission\":\"ADMINISTER_PROJECTS\",\"holder\":{\"type\":\"group\",\"parameter\":\"admins\"}}");
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        crawl("public_permissions={role}guest", SCRIPT);

        Assertions.assertEquals(List.of(group("devs")), roles(0));
    }

    @Test
    public void test_application_role_without_parameter_means_every_application_group() {
        cloudProject("classic", grant("applicationRole", null));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        crawl("", SCRIPT);

        Assertions.assertEquals(sorted(group("software-users"), group("core-users")), sorted(roles(0)));
    }

    @Test
    public void test_account_id_names_users_without_lookups() {
        cloudProject("classic", grant("user", "acc-u"), grant("reporter", null));
        cloudIssues(cloudIssue("1", "ABC-1", "\"reporter\":" + account("acc-rep", null)));
        crawl("user_name=account_id", SCRIPT);

        Assertions.assertEquals(sorted(user("acc-u"), user("acc-rep")), sorted(roles(0)));
        Assertions.assertTrue(server.getRequests().stream().noneMatch(r -> r.path().equals("/rest/api/3/user")));
    }

    @Test
    public void test_a_user_without_an_email_and_an_inactive_user_are_dropped() {
        cloudProject("classic", grant("user", "acc-hidden"), grant("user", "acc-gone"), grant("assignee", null), grant("group", "devs"));
        cloudIssues(
                cloudIssue("1", "ABC-1", "\"assignee\":{\"accountId\":\"acc-off\",\"emailAddress\":\"off@example.com\",\"active\":false}"));
        crawl("", SCRIPT);

        Assertions.assertEquals(List.of(group("devs")), roles(0));
    }

    // ===== issue security levels =====

    @Test
    public void test_a_secured_issue_needs_both_the_project_and_the_level() {
        cloudProject("classic", grant("group", "devs", "gid-devs"), grant("user", "acc-u"), grant("group", "readers", "gid-readers"));
        level("100", member("group", "devs", "gid-devs"), member("group", "secret", "gid-secret"), member("user", "acc-u", null),
                member("reporter", null, null));
        members("gid-devs", "acc-bob");
        members("gid-readers", "acc-carol", "acc-dave");
        members("gid-secret", "acc-carol", "acc-eve");
        cloudIssues(cloudIssue("1", "ABC-1", secured("100") + ",\"reporter\":" + account("acc-rep", "rep@example.com")));
        crawl("default_permissions={role}auditor", SCRIPT);

        // devs is in both layers; carol is in readers and secret; the reporter may not browse the project
        Assertions.assertEquals(
                sorted(group("devs"), user("u@example.com"), user("bob@example.com"), user("carol@example.com"), "Rauditor"),
                sorted(roles(0)));
        Assertions.assertTrue(deleted.isEmpty());
    }

    @Test
    public void test_anyone_browsing_leaves_the_level_and_no_public_role() {
        cloudProject("classic", grant("anyone", null));
        level("100", member("user", "acc-u", null), member("projectRole", "10", "10"));
        cloudIssues(cloudIssue("1", "ABC-1", secured("100")));
        crawl("public_permissions={role}guest", SCRIPT);

        Assertions.assertEquals(sorted(group("role-group"), user("u@example.com"), user("actor@example.com")), sorted(roles(0)));
    }

    @Test
    public void test_group_members_are_paged_and_read_once() {
        cloudProject("classic", grant("group", "a", "gid-a"));
        level("100", member("group", "b", "gid-b"));
        server.on("/rest/api/3/group/member", r -> {
            final boolean first = "0".equals(r.query().get("startAt"));
            return "gid-a".equals(r.query().get("groupId"))
                    ? json("{\"values\":[" + account(first ? "acc-x" : "acc-y", null) + "],\"isLast\":" + !first + "}")
                    : json("{\"values\":[" + account("acc-y", null) + "],\"isLast\":true}");
        });
        groupNames();
        cloudIssues(cloudIssue("1", "ABC-1", secured("100")), cloudIssue("2", "ABC-2", secured("100")));
        crawl("user_name=account_id", SCRIPT);

        Assertions.assertEquals(List.of(user("acc-y")), roles(0));
        Assertions.assertEquals(List.of(user("acc-y")), roles(1));
        Assertions.assertEquals(3, count("/rest/api/3/group/member"));
        Assertions.assertEquals(1, count("/rest/api/3/issuesecurityschemes/level/member") - 1);
    }

    @Test
    public void test_members_of_another_level_are_not_counted() {
        cloudProject("classic", grant("user", "acc-u"), grant("user", "acc-v"));
        server.on("/rest/api/3/issuesecurityschemes/level/member",
                r -> json("{\"values\":[{\"issueSecurityLevelId\":\"100\",\"holder\":{\"type\":\"user\",\"parameter\":\"acc-u\"}},"
                        + "{\"issueSecurityLevelId\":\"200\",\"holder\":{\"type\":\"user\",\"parameter\":\"acc-v\"}}],\"isLast\":true}"));
        cloudIssues(cloudIssue("1", "ABC-1", secured("100")));
        crawl("user_name=account_id", SCRIPT);

        Assertions.assertEquals(List.of(user("acc-u")), roles(0));
    }

    @Test
    public void test_more_roles_than_the_maximum_count_as_unreadable() {
        cloudProject("classic", grant("group", "devs", "gid-devs"));
        level("100", member("group", "devs", "gid-devs"));
        members("gid-devs", "acc-a", "acc-b", "acc-c");
        cloudIssues(cloudIssue("1", "ABC-1", secured("100")));
        crawl("max_permissions=3\ndefault_permissions={role}auditor", SCRIPT);

        Assertions.assertEquals(List.of("Rauditor"), roles(0));
    }

    @Test
    public void test_unreadable_group_members_leave_only_the_default_permissions() {
        cloudProject("classic", grant("group", "devs", "gid-devs"));
        level("100", member("group", "devs", "gid-devs"));
        server.on("/rest/api/3/group/member", r -> status(403, "{}"));
        cloudIssues(cloudIssue("1", "ABC-1", secured("100")));
        crawl("", SCRIPT);

        Assertions.assertTrue(stored.isEmpty());
        Assertions.assertEquals(1, deleted.size());
    }

    @Test
    public void test_a_secured_issue_with_a_hidden_level_is_unreadable() {
        cloudProject("classic", grant("group", "devs", "gid-devs"));
        level("100", member("group", "devs", "gid-devs"));
        cloudIssues(List.of("1"), cloudIssue("1", "ABC-1", ""));
        crawl("default_permissions={role}auditor", SCRIPT);

        Assertions.assertEquals(List.of("Rauditor"), roles(0));
    }

    @Test
    public void test_forbidden_security_levels_fail_the_crawl() {
        cloudProject("classic", grant("group", "devs"));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        server.on("/rest/api/3/issuesecurityschemes/level/member", r -> status(403, "{}"));

        Assertions.assertThrows(DataStoreException.class, () -> crawl("", SCRIPT));
        Assertions.assertTrue(stored.isEmpty());
    }

    @Test
    public void test_secured_issues_of_data_center_are_skipped_and_removed() {
        dataCenterProject("software", grant("group", "devs"));
        search("/rest/api/2/search", List.of("3"), dataCenterIssue("1", "ABC-1", ""), dataCenterIssue("2", "ABC-2", secured("100")),
                dataCenterIssue("3", "ABC-3", ""));
        server.on("/rest/api/2/issue/1/comment", r -> json("{\"comments\":[]}"));
        crawl("deployment=datacenter\nuser_name=username", SCRIPT);

        Assertions.assertEquals(1, stored.size());
        Assertions.assertEquals(server.getBaseUrl() + "/browse/ABC-1", stored.get(0).get("url"));
        Assertions.assertEquals(2, deleted.size());
        Assertions.assertTrue(deleted.stream().anyMatch(q -> q.contains("/browse/ABC-2")), deleted.toString());
        Assertions.assertTrue(deleted.stream().anyMatch(q -> q.contains("/browse/ABC-3")), deleted.toString());
    }

    @Test
    public void test_team_managed_projects_are_skipped() {
        cloudProject("next-gen", grant("group", "devs"));
        cloudIssues(cloudIssue("1", "ABC-1", ""), cloudIssue("2", "ABC-2", ""));
        crawl("default_permissions={role}auditor", SCRIPT);

        Assertions.assertTrue(stored.isEmpty());
        Assertions.assertEquals(2, deleted.size());
        Assertions.assertEquals(1, count("/rest/api/3/project/ABC"));
    }

    @Test
    public void test_restricted_and_internal_comments_are_dropped() {
        cloudProject("classic", grant("group", "devs"));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        comments("1", "{\"body\":" + adf("open") + ",\"jsdPublic\":true},{\"body\":" + adf("internal") + ",\"jsdPublic\":false},"
                + "{\"body\":" + adf("restricted") + ",\"visibility\":{\"type\":\"role\",\"value\":\"Developers\"}}");
        crawl("", SCRIPT);

        final String content = (String) stored.get(0).get("content");
        Assertions.assertTrue(content.contains("open"), content);
        Assertions.assertFalse(content.contains("internal"), content);
        Assertions.assertFalse(content.contains("restricted"), content);
    }

    @Test
    public void test_without_issue_roles_nothing_about_permissions_is_read() {
        cloudProject("next-gen");
        cloudIssues(cloudIssue("1", "ABC-1", "\"security\":{\"id\":\"100\"}"));
        comments("1", "{\"body\":" + adf("restricted") + ",\"visibility\":{\"type\":\"role\",\"value\":\"Developers\"}}");
        crawl("", "url=issue.view_url\ncontent=issue.comments");

        Assertions.assertEquals(1, stored.size());
        Assertions.assertTrue(((String) stored.get(0).get("content")).contains("restricted"));
        Assertions.assertEquals(0, count("/rest/api/3/applicationrole"));
        Assertions.assertEquals(0, count("/rest/api/3/project/ABC"));
        Assertions.assertTrue(deleted.isEmpty());
        Assertions.assertFalse(lastParams.asMap().containsKey("keep_expires_docs"));
    }

    @Test
    public void test_keep_expires_docs_is_off_with_permissions() {
        cloudProject("classic", grant("group", "devs"));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        crawl("", SCRIPT);

        Assertions.assertEquals("false", lastParams.getAsString("keep_expires_docs"));
    }

    @Test
    public void test_forbidden_permission_endpoints_fail_the_crawl_before_anything_is_stored() {
        cloudProject("classic", grant("group", "devs"));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        server.on("/rest/api/3/applicationrole", r -> status(403, "{}"));

        Assertions.assertThrows(DataStoreException.class, () -> crawl("", SCRIPT));
        Assertions.assertTrue(stored.isEmpty());
        Assertions.assertTrue(deleted.isEmpty());
    }

    @Test
    public void test_an_unreadable_layer_leaves_only_the_default_permissions() {
        cloudProject("classic", grant("group", "devs"), grant("projectRole", "10"), grant("anyone", null));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        server.on("/rest/api/3/project/ABC/role/10", r -> status(403, "{}"));
        final DataConfig dataConfig = config("default_permissions={role}auditor\npublic_permissions={role}guest", SCRIPT);
        dataConfig.setPermissions(new String[] { "Rguest" });
        run(dataConfig);

        Assertions.assertEquals(List.of("Rauditor"), roles(0));
        Assertions.assertTrue(deleted.isEmpty());
    }

    @Test
    public void test_an_unreadable_layer_without_default_permissions_removes_the_document() {
        cloudProject("classic", grant("projectRole", "10"));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        server.on("/rest/api/3/project/ABC/role/10", r -> status(403, "{}"));
        crawl("", SCRIPT);

        Assertions.assertTrue(stored.isEmpty());
        Assertions.assertEquals(1, deleted.size());
        Assertions.assertTrue(deleted.get(0).contains("/browse/ABC-1"), deleted.get(0));
    }

    @Test
    public void test_nobody_to_read_an_issue_removes_it() {
        cloudProject("classic", grant("reporter", null));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        crawl("", SCRIPT);

        Assertions.assertTrue(stored.isEmpty());
        Assertions.assertEquals(1, deleted.size());
    }

    @Test
    public void test_config_permissions_are_added() {
        cloudProject("classic", grant("group", "devs"));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        final DataConfig dataConfig = config("", SCRIPT);
        dataConfig.setPermissions(new String[] { "Rsupport" });
        run(dataConfig);

        Assertions.assertEquals(sorted(group("devs"), "Rsupport"), sorted(roles(0)));
    }

    @Test
    public void test_user_name_is_required_with_issue_roles() {
        cloudProject("classic", grant("group", "devs"));
        cloudIssues(cloudIssue("1", "ABC-1", ""));

        Assertions.assertThrows(DataStoreException.class, () -> crawl("user_name=", SCRIPT));
        Assertions.assertThrows(DataStoreException.class, () -> crawl("user_name=username", SCRIPT));
        Assertions.assertTrue(stored.isEmpty());
    }

    // ===== listings cut short =====

    @Test
    public void test_an_empty_page_which_claims_more_fails_the_crawl() {
        cloudProject("classic", grant("group", "devs"));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        listing("/rest/api/3/search/jql", "{\"issues\":[],\"isLast\":false,\"nextPageToken\":\"t2\"}");

        assertCrawlFails("");
    }

    @Test
    public void test_a_cursor_which_does_not_advance_fails_the_crawl() {
        cloudProject("classic", grant("group", "devs"));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        listing("/rest/api/3/search/jql",
                "{\"issues\":[" + cloudIssue("1", "ABC-1", "") + "],\"isLast\":false,\"nextPageToken\":\"same\"}");

        assertCrawlFails("");
    }

    @Test
    public void test_a_page_without_a_token_which_is_not_the_last_fails_the_crawl() {
        cloudProject("classic", grant("group", "devs"));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        listing("/rest/api/3/search/jql", "{\"issues\":[" + cloudIssue("1", "ABC-1", "") + "],\"isLast\":false}");

        assertCrawlFails("");
    }

    @Test
    public void test_a_page_without_a_token_and_without_is_last_is_the_last_one() {
        cloudProject("classic", grant("group", "devs"));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        listing("/rest/api/3/search/jql", "{\"issues\":[" + cloudIssue("1", "ABC-1", "") + "]}");

        crawl("", SCRIPT);
        Assertions.assertEquals(1, stored.size());
    }

    @Test
    public void test_a_blank_search_response_fails_the_crawl() {
        cloudProject("classic", grant("group", "devs"));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        listing("/rest/api/3/search/jql", "");

        assertCrawlFails("");
    }

    @Test
    public void test_a_search_response_without_issues_fails_the_crawl() {
        cloudProject("classic", grant("group", "devs"));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        listing("/rest/api/3/search/jql", "{}");

        assertCrawlFails("");
    }

    @Test
    public void test_an_ignored_offset_fails_the_crawl() {
        dataCenterProject("software", grant("group", "devs"));
        dataCenterIssues(dataCenterIssue("1", "ABC-1", ""));
        listing("/rest/api/2/search", "{\"issues\":[" + dataCenterIssue("1", "ABC-1", "") + "],\"startAt\":0,\"total\":3}");

        assertCrawlFails("deployment=datacenter\nuser_name=username");
    }

    @Test
    public void test_a_cut_short_listing_of_secured_issues_fails_before_anything_is_stored() {
        cloudProject("classic", grant("group", "devs"));
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        server.on("/rest/api/3/search/jql",
                r -> "level is not EMPTY".equals(r.query().get("jql")) ? json("{\"issues\":[],\"isLast\":false,\"nextPageToken\":\"t\"}")
                        : json("{\"issues\":[" + cloudIssue("1", "ABC-1", "") + "],\"isLast\":true}"));

        assertCrawlFails("");
        Assertions.assertTrue(stored.isEmpty());
    }

    @Test
    public void test_without_issue_roles_a_cut_short_listing_only_stops_the_paging() {
        cloudProject("classic");
        cloudIssues(cloudIssue("1", "ABC-1", ""));
        listing("/rest/api/3/search/jql", "{\"issues\":[],\"isLast\":false,\"nextPageToken\":\"t2\"}");

        crawl("", "url=issue.view_url");
        Assertions.assertTrue(stored.isEmpty());
    }

    // ===== transient failures =====

    @Test
    public void test_a_transient_failure_of_a_project_fails_the_crawl() {
        assertTransientFailure("/rest/api/3/project/ABC", failure(503));
        assertTransientFailure("/rest/api/3/project/ABC", failure(401));
        assertTransientFailure("/rest/api/3/project/ABC", json("<html>maintenance</html>"));
    }

    @Test
    public void test_a_transient_failure_of_a_permission_scheme_fails_the_crawl() {
        assertTransientFailure("/rest/api/3/project/ABC/permissionscheme", failure(500));
        assertTransientFailure("/rest/api/3/permissionscheme/7/permission", failure(429));
    }

    @Test
    public void test_a_transient_failure_of_a_role_or_a_user_fails_the_crawl() {
        assertTransientFailure("/rest/api/3/project/ABC/role/10", failure(502));
        assertTransientFailure("/rest/api/3/user", failure(503));
    }

    @Test
    public void test_a_transient_failure_of_a_security_level_fails_the_crawl() {
        assertTransientLevelFailure("/rest/api/3/issuesecurityschemes/level/member", failure(503));
        assertTransientLevelFailure("/rest/api/3/group/member", failure(500));
        assertTransientLevelFailure("/rest/api/3/group/bulk", failure(429));
    }

    private void assertTransientLevelFailure(final String path, final MockAtlassianServer.MockResponse response) {
        cloudProject("classic", grant("group", "devs", "gid-devs"));
        level("100", member("group", "devs", "gid-devs"));
        members("gid-devs", "acc-a");
        cloudIssues(cloudIssue("1", "ABC-1", secured("100")));
        // the preflight asks for one member and no level
        server.on(path,
                r -> r.path().endsWith("level/member") && !r.query().containsKey("levelId") ? json("{\"values\":[],\"isLast\":true}")
                        : response);

        assertCrawlFails("default_permissions={role}auditor");
        Assertions.assertTrue(stored.isEmpty(), stored.toString());
    }

    @Test
    public void test_a_member_listing_cut_short_fails_the_crawl() {
        assertTransientLevelFailure("/rest/api/3/group/member", json("{\"values\":[],\"isLast\":false}"));
        assertTransientLevelFailure("/rest/api/3/issuesecurityschemes/level/member", json("{\"values\":[],\"isLast\":false}"));
    }

    @Test
    public void test_a_member_listing_which_ignores_the_offset_fails_the_crawl() {
        assertTransientLevelFailure("/rest/api/3/group/member",
                json("{\"values\":[" + account("acc-a", null) + "],\"startAt\":0,\"isLast\":false}"));
    }

    private void assertTransientFailure(final String path, final MockAtlassianServer.MockResponse response) {
        cloudProject("classic", grant("group", "devs"), grant("projectRole", "10"), grant("user", "acc-u"));
        cloudIssues(cloudIssue("1", "ABC-1", ""), cloudIssue("2", "ABC-2", ""));
        server.on(path, r -> response);

        assertCrawlFails("default_permissions={role}auditor");
        Assertions.assertTrue(stored.isEmpty(), stored.toString());
    }

    private static MockAtlassianServer.MockResponse failure(final int status) {
        return new MockAtlassianServer.MockResponse(status, Map.of("Retry-After", "0"), "{}");
    }

    private void listing(final String path, final String body) {
        server.on(path,
                r -> json("level is not EMPTY".equals(r.query().get("jql")) ? "{\"issues\":[],\"isLast\":true,\"total\":0}" : body));
    }

    private void assertCrawlFails(final String params) {
        // a DataStoreException from the listing, or a DataStoreCrawlingException which aborts the crawl from an issue
        Assertions.assertThrows(RuntimeException.class, () -> crawl(params, SCRIPT));
        Assertions.assertTrue(deleted.isEmpty(), deleted.toString());
    }

    // ===== Data Center =====

    @Test
    public void test_data_center_holders() {
        dataCenterProject("software",
                "{\"permission\":\"BROWSE_PROJECTS\",\"holder\":{\"type\":\"user\",\"parameter\":\"JIRAUSER1\","
                        + "\"user\":{\"name\":\"alice\",\"key\":\"JIRAUSER1\",\"emailAddress\":\"alice@example.com\"}}}",
                grant("group", "devs"), grant("projectRole", "10"), grant("applicationRole", null), grant("projectLead", null),
                grant("reporter", null));
        dataCenterIssues(dataCenterIssue("1", "ABC-1", "\"reporter\":{\"name\":\"rep\",\"active\":true}"));
        crawl("deployment=datacenter\nuser_name=username", SCRIPT);

        Assertions.assertEquals(sorted(group("devs"), group("role-group"), group("software-users"), user("alice"), user("actor"),
                user("lead"), user("rep")), sorted(roles(0)));
    }

    @Test
    public void test_data_center_looks_up_emails() {
        dataCenterProject("software", grant("projectRole", "10"));
        dataCenterIssues(dataCenterIssue("1", "ABC-1", ""));
        server.on("/rest/api/2/user",
                r -> json("{\"name\":\"" + r.query().get("username") + "\",\"emailAddress\":\"actor@example.com\",\"active\":true}"));
        crawl("deployment=datacenter\nuser_name=email", SCRIPT);

        Assertions.assertEquals(sorted(group("role-group"), user("actor@example.com")), sorted(roles(0)));
    }

    @Test
    public void test_data_center_service_project_keeps_only_comments_marked_public() {
        dataCenterProject("service_desk", grant("group", "devs"));
        dataCenterIssues(dataCenterIssue("1", "ABC-1", ""));
        server.on("/rest/api/2/issue/1/comment",
                r -> json("{\"comments\":[{\"body\":" + adf("open")
                        + ",\"properties\":[{\"key\":\"sd.public.comment\",\"value\":{\"internal\":false}}]}," + "{\"body\":"
                        + adf("internal") + ",\"properties\":[{\"key\":\"sd.public.comment\",\"value\":{\"internal\":true}}]},"
                        + "{\"body\":" + adf("unmarked") + "}]}"));
        crawl("deployment=datacenter\nuser_name=username", SCRIPT);

        final String content = (String) stored.get(0).get("content");
        Assertions.assertTrue(content.contains("open"), content);
        Assertions.assertFalse(content.contains("internal"), content);
        Assertions.assertFalse(content.contains("unmarked"), content);
        Assertions.assertTrue(
                server.getRequests().stream().anyMatch(r -> r.path().endsWith("/comment") && "properties".equals(r.query().get("expand"))));
    }

    // ===== fixtures =====

    private static String adf(final String text) {
        return "{\"type\":\"doc\",\"content\":[{\"type\":\"text\",\"text\":\"" + text + "\"}]}";
    }

    private static String grant(final String type, final String parameter) {
        return grant(type, parameter, null);
    }

    private static String grant(final String type, final String parameter, final String value) {
        return "{\"permission\":\"BROWSE_PROJECTS\",\"holder\":{\"type\":\"" + type + "\""
                + (parameter == null ? "" : ",\"parameter\":\"" + parameter + "\"") + (value == null ? "" : ",\"value\":\"" + value + "\"")
                + "}}";
    }

    private static String account(final String id, final String email) {
        return "{\"accountId\":\"" + id + "\",\"active\":true" + (email == null ? "" : ",\"emailAddress\":\"" + email + "\"") + "}";
    }

    private void cloudProject(final String style, final String... grants) {
        server.on("/rest/api/3/issuesecurityschemes/level/member", r -> json("{\"values\":[],\"isLast\":true}"));
        server.on("/rest/api/3/applicationrole",
                r -> json("[{\"key\":\"jira-software\",\"groupDetails\":[{\"name\":\"software-users\",\"groupId\":\"g1\"}]},"
                        + "{\"key\":\"jira-core\",\"groups\":[\"core-users\"]}]"));
        server.on("/rest/api/3/project/ABC", r -> json("{\"key\":\"ABC\",\"style\":\"" + style + "\",\"projectTypeKey\":\"software\","
                + "\"lead\":{\"accountId\":\"acc-lead\",\"active\":true}}"));
        server.on("/rest/api/3/project/ABC/permissionscheme", r -> json("{\"id\":7}"));
        server.on("/rest/api/3/permissionscheme/7/permission", r -> json("{\"permissions\":[" + String.join(",", grants) + "]}"));
        server.on("/rest/api/3/project/ABC/role/10",
                r -> json("{\"actors\":[{\"type\":\"atlassian-group-role-actor\",\"actorGroup\":{\"name\":\"role-group\","
                        + "\"groupId\":\"g2\"}},{\"type\":\"atlassian-user-role-actor\",\"actorUser\":{\"accountId\":\"acc-actor\"}}]}"));
        server.on("/rest/api/3/user", r -> {
            final String id = r.query().get("accountId");
            if ("acc-gone".equals(id)) {
                return status(404, "{}");
            }
            final String email = "acc-hidden".equals(id) ? "" : ",\"emailAddress\":\"" + id.substring(4) + "@example.com\"";
            return json("{\"accountId\":\"" + id + "\",\"active\":true" + email + "}");
        });
    }

    private static String cloudIssue(final String id, final String key, final String fields) {
        return "{\"id\":\"" + id + "\",\"key\":\"" + key + "\",\"fields\":{\"summary\":\"S\",\"project\":{\"key\":\"ABC\"},"
                + "\"updated\":\"2026-08-01T00:00:00.000+0000\"" + (fields.isEmpty() ? "" : "," + fields) + "}}";
    }

    private void cloudIssues(final String... issues) {
        cloudIssues(List.of(), issues);
    }

    private void cloudIssues(final List<String> securedIds, final String... issues) {
        search("/rest/api/3/search/jql", securedIds, issues);
        for (int i = 1; i <= issues.length; i++) {
            comments(Integer.toString(i), "");
        }
    }

    private void search(final String path, final List<String> securedIds, final String... issues) {
        server.on(path, r -> {
            if ("level is not EMPTY".equals(r.query().get("jql"))) {
                return json("{\"issues\":[" + securedIds.stream().map(id -> "{\"id\":\"" + id + "\"}").collect(Collectors.joining(","))
                        + "],\"isLast\":true,\"total\":" + securedIds.size() + "}");
            }
            return json("{\"issues\":[" + String.join(",", issues) + "],\"isLast\":true,\"total\":" + issues.length + "}");
        });
    }

    private static String secured(final String levelId) {
        return "\"security\":{\"id\":\"" + levelId + "\"}";
    }

    private static String member(final String type, final String parameter, final String value) {
        return "{\"type\":\"" + type + "\"" + (parameter == null ? "" : ",\"parameter\":\"" + parameter + "\"")
                + (value == null ? "" : ",\"value\":\"" + value + "\"") + "}";
    }

    private void level(final String levelId, final String... holders) {
        server.on("/rest/api/3/issuesecurityschemes/level/member",
                r -> json("{\"values\":[" + Arrays.stream(holders)
                        .map(holder -> "{\"issueSecurityLevelId\":\"" + levelId + "\",\"holder\":" + holder + "}")
                        .collect(Collectors.joining(",")) + "],\"isLast\":true}"));
        groupNames();
    }

    private void groupNames() {
        server.on("/rest/api/3/group/bulk", r -> json("{\"values\":[{\"groupId\":\"" + r.query().get("groupId") + "\",\"name\":\""
                + r.query().get("groupId").substring(4) + "\"}],\"isLast\":true}"));
    }

    private final Map<String, String> groupMembers = new ConcurrentHashMap<>();

    private void members(final String groupId, final String... ids) {
        groupMembers.put(groupId, Arrays.stream(ids).map(id -> account(id, null)).collect(Collectors.joining(",")));
        server.on("/rest/api/3/group/member",
                r -> json("{\"values\":[" + groupMembers.getOrDefault(r.query().get("groupId"), "") + "],\"isLast\":true}"));
    }

    private void comments(final String issueId, final String comments) {
        server.on("/rest/api/3/issue/" + issueId + "/comment", r -> json("{\"comments\":[" + comments + "]}"));
    }

    private void dataCenterProject(final String type, final String... grants) {
        server.on("/rest/api/2/applicationrole", r -> json("[{\"key\":\"jira-software\",\"groups\":[\"software-users\"]}]"));
        server.on("/rest/api/2/project/ABC",
                r -> json("{\"key\":\"ABC\",\"projectTypeKey\":\"" + type + "\",\"lead\":{\"name\":\"lead\",\"active\":true}}"));
        server.on("/rest/api/2/project/ABC/permissionscheme", r -> json("{\"id\":7}"));
        server.on("/rest/api/2/permissionscheme/7/permission", r -> json("{\"permissions\":[" + String.join(",", grants) + "]}"));
        server.on("/rest/api/2/project/ABC/role/10",
                r -> json("{\"actors\":[{\"type\":\"atlassian-group-role-actor\",\"name\":\"role-group\"},"
                        + "{\"type\":\"atlassian-user-role-actor\",\"name\":\"actor\"}]}"));
    }

    private static String dataCenterIssue(final String id, final String key, final String fields) {
        return cloudIssue(id, key, fields);
    }

    private void dataCenterIssues(final String... issues) {
        search("/rest/api/2/search", List.of(), issues);
        server.on("/rest/api/2/issue/1/comment", r -> json("{\"comments\":[]}"));
    }

    private DataConfig config(final String params, final String script) {
        final Map<String, String> values = new LinkedHashMap<>();
        values.put("home", server.getBaseUrl());
        values.put("deployment", "cloud");
        values.put("auth_type", "basic");
        values.put("basic.username", "admin");
        values.put("basic.password", "secret");
        values.put("user_name", "email");
        for (final String line : params.split("\n")) {
            final int pos = line.indexOf('=');
            if (pos > 0) {
                values.put(line.substring(0, pos), line.substring(pos + 1));
            }
        }
        final DataConfig dataConfig = new DataConfig();
        dataConfig.setId("test");
        dataConfig.setName("test");
        dataConfig.setBoost(1.0f);
        dataConfig.setHandlerParameter(
                values.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining("\n")));
        dataConfig.setHandlerScript(script);
        return dataConfig;
    }

    private void crawl(final String params, final String script) {
        run(config(params, script));
    }

    private void run(final DataConfig dataConfig) {
        final JiraDataStore dataStore = new JiraDataStore() {
            // not annotated, so that the test still compiles against a data store which never deletes
            protected long deleteDocumentByQuery(final QueryBuilder queryBuilder) {
                deleted.add(queryBuilder.toString());
                return 1;
            }
        };
        lastParams = new DataStoreParams();
        dataStore.store(dataConfig, new IndexUpdateCallback() {
            @Override
            public void store(final DataStoreParams params, final Map<String, Object> dataMap) {
                stored.add(dataMap);
            }

            @Override
            public long getDocumentSize() {
                return stored.size();
            }

            @Override
            public long getExecuteTime() {
                return 0;
            }

            @Override
            public void commit() {
            }
        }, lastParams);
    }

    @SuppressWarnings("unchecked")
    private List<String> roles(final int index) {
        return (List<String>) stored.get(index).get("role");
    }

    private long count(final String path) {
        return server.getRequests().stream().filter(r -> r.path().equals(path)).count();
    }

    private static String user(final String name) {
        return ComponentUtil.getSystemHelper().getSearchRoleByUser(name);
    }

    private static String group(final String name) {
        return ComponentUtil.getSystemHelper().getSearchRoleByGroup(name);
    }

    private static List<String> sorted(final String... values) {
        return sorted(List.of(values));
    }

    private static List<String> sorted(final List<String> values) {
        return values.stream().sorted().toList();
    }
}
