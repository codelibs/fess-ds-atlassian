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

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.codelibs.fess.app.service.FailureUrlService;
import org.codelibs.fess.crawler.container.StandardCrawlerContainer;
import org.codelibs.fess.crawler.extractor.ExtractorFactory;
import org.codelibs.fess.crawler.extractor.impl.TikaExtractor;
import org.codelibs.fess.crawler.filter.UrlFilter;
import org.codelibs.fess.crawler.helper.ContentLengthHelper;
import org.codelibs.fess.crawler.helper.impl.MimeTypeHelperImpl;
import org.codelibs.fess.ds.callback.IndexUpdateCallback;
import org.codelibs.fess.entity.DataStoreParams;
import org.codelibs.fess.exception.DataStoreCrawlingException;
import org.codelibs.fess.exception.DataStoreException;
import org.codelibs.fess.helper.CrawlerStatsHelper;
import org.codelibs.fess.helper.CrawlingInfoHelper;
import org.codelibs.fess.helper.PermissionHelper;
import org.codelibs.fess.helper.SystemHelper;
import org.codelibs.fess.opensearch.config.exentity.CrawlingConfig;
import org.codelibs.fess.opensearch.config.exentity.DataConfig;
import org.codelibs.fess.opensearch.config.exentity.FailureUrl;
import org.codelibs.fess.script.ScriptEngineFactory;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.util.ComponentUtil;
import org.codelibs.fesen.opensearch.index.query.QueryBuilder;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

public class ConfluencePermissionSyncTest extends UnitDsTestCase {

    private static final String SCRIPT = "url=content.view_url\ncontent=content.body\ncomment=content.comments\nrole=content.roles";

    private final List<Map<String, Object>> stored = new ArrayList<>();

    private final List<String> deleted = new ArrayList<>();

    private DataStoreParams lastParams;

    private MockAtlassianServer server;

    private final Map<String, String> pageBodies = new LinkedHashMap<>();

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
        final StandardCrawlerContainer container = new StandardCrawlerContainer().singleton("tikaExtractor", TikaExtractor.class)
                .singleton("mimeTypeHelper", MimeTypeHelperImpl.class)
                .singleton("contentLengthHelper", ContentLengthHelper.class)
                .singleton("extractorFactory", ExtractorFactory.class);
        ComponentUtil.register(container.getComponent("extractorFactory"), "extractorFactory");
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

        // the space SP (id 100) lets the groups devs and staff and the user acc-u read
        space(spaceGrant("group", "gid-devs", "read", "space"), spaceGrant("group", "gid-staff", "read", "space"),
                spaceGrant("user", "acc-u", "read", "space"));
        group("gid-devs", "devs", "acc-d1", "acc-d2");
        group("gid-staff", "staff", "acc-d1", "acc-s1");
        group("gid-ops", "ops", "acc-d2", "acc-o1");
        for (final String id : List.of("acc-u", "acc-d1", "acc-d2", "acc-s1", "acc-o1", "acc-r")) {
            server.on("/wiki/rest/api/user/" + id, r -> json(account(id)));
        }
        server.on("/wiki/rest/api/user", r -> json(account(r.query().get("accountId"))));
        server.on("/wiki/api/v2/spaces", r -> results("{\"id\":\"100\",\"key\":\"SP\"}"));
        server.on("/wiki/api/v2/pages", r -> results());
        server.on("/wiki/rest/api/group", r -> json("{\"results\":[],\"start\":0,\"size\":0}"));
    }

    @Override
    public void tearDown(final TestInfo testInfo) throws Exception {
        server.close();
        super.tearDown(testInfo);
    }

    // ===== layers =====

    @Test
    public void test_an_unrestricted_page_gets_the_space_readers() {
        pages("1");
        page("1", List.of(), "");
        crawl("public_permissions={role}guest\ndefault_permissions={role}auditor", SCRIPT);

        Assertions.assertEquals(sorted(groupRole("devs"), groupRole("staff"), userRole("acc-u@example.com"), "Rauditor"), sorted(roles(0)));
    }

    @Test
    public void test_only_space_view_grants_of_users_and_groups_count() {
        space(spaceGrant("group", "gid-devs", "read", "space"), spaceGrant("group", "gid-ops", "create", "page"),
                spaceGrant("group", "gid-staff", "administer", "space"), spaceGrant("role", "role-1", "read", "space"),
                spaceGrant("somethingNew", "x", "read", "space"));
        pages("1");
        page("1", List.of(), "");
        crawl("", SCRIPT);

        Assertions.assertEquals(List.of(groupRole("devs")), roles(0));
    }

    @Test
    public void test_a_restricted_page_needs_the_space_and_its_restriction() {
        pages("1");
        page("1", List.of(), "", grant("group", "gid-devs"), grant("group", "gid-ops"), grant("user", "acc-r"), update("user", "acc-u"));
        crawl("", SCRIPT);

        // devs is in both layers; acc-d2 is in ops and devs; acc-u may edit and so view; acc-r and acc-o1 may not view the space
        Assertions.assertEquals(
                sorted(groupRole("devs"), userRole("acc-d1@example.com"), userRole("acc-d2@example.com"), userRole("acc-u@example.com")),
                sorted(roles(0)));
    }

    @Test
    public void test_a_page_restricted_to_its_editors_is_not_readable_by_the_space() {
        pages("1");
        page("1", List.of(), "", update("user", "acc-u"));
        crawl("", SCRIPT);

        Assertions.assertEquals(List.of(userRole("acc-u@example.com")), roles(0));
    }

    @Test
    public void test_an_ancestor_restricted_to_its_editors_narrows_the_readers() {
        pages("3");
        page("3", List.of(ancestor("1", "page")), "");
        permissions("pages/1", update("user", "acc-u"));
        ancestors("pages/1");
        crawl("", SCRIPT);

        Assertions.assertEquals(List.of(userRole("acc-u@example.com")), roles(0));
    }

    @Test
    public void test_an_edit_restriction_does_not_narrow_the_readers() {
        pages("1");
        page("1", List.of(), "", update("user", "acc-u"));
        state("pages/1", "EDIT_RESTRICTED");
        crawl("", SCRIPT);

        Assertions.assertEquals(sorted(groupRole("devs"), groupRole("staff"), userRole("acc-u@example.com")), sorted(roles(0)));
    }

    @Test
    public void test_a_view_restriction_which_names_nobody_hides_the_page() {
        pages("1");
        page("1", List.of(), "");
        state("pages/1", "VIEW_RESTRICTED");
        crawl("", SCRIPT);

        Assertions.assertTrue(stored.isEmpty());
        Assertions.assertEquals(1, deleted.size());
    }

    @Test
    public void test_an_unknown_restriction_state_leaves_only_the_default_permissions() {
        pages("1");
        page("1", List.of(), "");
        state("pages/1", "SOMETHING_NEW");
        crawl("default_permissions={role}auditor", SCRIPT);

        Assertions.assertEquals(List.of("Rauditor"), roles(0));
    }

    @Test
    public void test_every_restricted_ancestor_narrows_the_readers() {
        pages("3");
        page("3", List.of(ancestor("1", "page"), ancestor("2", "folder")), "", grant("group", "gid-devs"), grant("group", "gid-staff"));
        permissions("pages/1", grant("group", "gid-devs"), grant("group", "gid-staff"));
        permissions("folders/2", grant("group", "gid-staff"), grant("user", "acc-u"));
        ancestors("pages/1");
        crawl("", SCRIPT);

        // staff is in every layer; acc-u is in the space and the folder but not in the page restriction
        Assertions.assertEquals(sorted(groupRole("staff"), userRole("acc-d1@example.com"), userRole("acc-s1@example.com")),
                sorted(roles(0)));
    }

    @Test
    public void test_ancestors_are_climbed_to_the_top() {
        pages("4");
        page("4", List.of(ancestor("3", "whiteboard")), "");
        permissions("whiteboards/3");
        ancestors("whiteboards/3", ancestor("2", "database"));
        permissions("databases/2");
        ancestors("databases/2", ancestor("1", "page"));
        permissions("pages/1", grant("user", "acc-u"));
        ancestors("pages/1");
        crawl("", SCRIPT);

        Assertions.assertEquals(List.of(userRole("acc-u@example.com")), roles(0));
    }

    @Test
    public void test_a_blog_post_inherits_no_restriction() {
        contents(content("7", "blogpost"));
        permissions("blogposts/7", grant("user", "acc-u"));
        crawl("", SCRIPT);

        Assertions.assertEquals(List.of(userRole("acc-u@example.com")), roles(0));
        Assertions.assertTrue(server.getRequests().stream().noneMatch(r -> r.path().endsWith("/ancestors")));
    }

    @Test
    public void test_restriction_listing_is_paginated() {
        pages("1");
        page("1", List.of(), "");
        state("pages/1", "VIEW_RESTRICTED");
        server.on("/wiki/api/v2/pages/1/permissions", r -> r.query().containsKey("cursor") ? results(grant("group", "gid-devs"))
                : json("{\"results\":[],\"_links\":{\"next\":\"/wiki/api/v2/pages/1/permissions?cursor=c2\"}}"));
        crawl("", SCRIPT);

        Assertions.assertEquals(sorted(groupRole("devs"), userRole("acc-d1@example.com"), userRole("acc-d2@example.com")),
                sorted(roles(0)));
    }

    @Test
    public void test_account_id_names_users_without_lookups() {
        pages("1");
        page("1", List.of(), "", grant("user", "acc-u"));
        crawl("user_name=account_id", SCRIPT);

        Assertions.assertEquals(List.of(userRole("acc-u")), roles(0));
        Assertions.assertTrue(server.getRequests().stream().noneMatch(r -> r.path().equals("/wiki/rest/api/user")));
    }

    @Test
    public void test_config_permissions_are_added() {
        pages("1");
        page("1", List.of(), "", grant("user", "acc-u"));
        crawl("", SCRIPT, "Rowner");

        Assertions.assertEquals(sorted(userRole("acc-u@example.com"), "Rowner"), sorted(roles(0)));
    }

    // ===== unreadable =====

    @Test
    public void test_an_unreadable_layer_leaves_only_the_default_permissions() {
        pages("1", "2", "3", "4", "5");
        // an embed or an unknown ancestor
        page("1", List.of(ancestor("9", "embed")), "");
        page("2", List.of(ancestor("8", "hologram")), "");
        // the restriction of the page, the ancestors and the restriction of an ancestor cannot be read
        page("3", List.of(), "");
        state("pages/3", "VIEW_RESTRICTED");
        server.on("/wiki/api/v2/pages/3/permissions", r -> status(403, "{}"));
        permissions("pages/4");
        server.on("/wiki/api/v2/pages/4/ancestors", r -> status(404, "{}"));
        page("5", List.of(ancestor("7", "folder")), "");
        state("folders/7", "VIEW_RESTRICTED");
        server.on("/wiki/api/v2/folders/7/permissions", r -> status(403, "{}"));
        ancestors("folders/7");
        crawl("default_permissions={role}auditor", SCRIPT, "Rowner");

        Assertions.assertEquals(5, stored.size());
        stored.forEach(data -> Assertions.assertEquals(List.of("Rauditor"), data.get("role")));
    }

    @Test
    public void test_an_unreadable_layer_without_default_permissions_skips_and_removes_the_page() {
        pages("1");
        page("1", List.of(ancestor("9", "embed")), "");
        crawl("", SCRIPT, "Rowner");

        Assertions.assertTrue(stored.isEmpty());
        Assertions.assertEquals(1, deleted.size());
        Assertions.assertTrue(deleted.get(0).contains("/pages/1"), deleted.get(0));
    }

    @Test
    public void test_a_page_nobody_may_read_is_skipped_and_removed() {
        space();
        pages("1");
        page("1", List.of(), "");
        crawl("", SCRIPT);

        Assertions.assertTrue(stored.isEmpty());
        Assertions.assertEquals(1, deleted.size());
    }

    @Test
    public void test_unreadable_group_members_are_unreadable() {
        server.on("/wiki/rest/api/group/gid-devs/membersByGroupId", r -> status(403, "{}"));
        pages("1");
        page("1", List.of(), "", grant("user", "acc-u"));
        crawl("default_permissions={role}auditor", SCRIPT);

        Assertions.assertEquals(List.of("Rauditor"), roles(0));
    }

    @Test
    public void test_max_permissions_caps_a_restricted_page() {
        pages("1");
        page("1", List.of(), "", grant("group", "gid-devs"));
        crawl("max_permissions=2\ndefault_permissions={role}auditor", SCRIPT);

        Assertions.assertEquals(List.of("Rauditor"), roles(0));
    }

    // ===== listings cut short =====

    @Test
    public void test_a_restriction_listing_cut_short_fails_the_crawl() {
        pages("1");
        page("1", List.of(), "");
        state("pages/1", "VIEW_RESTRICTED");
        server.on("/wiki/api/v2/pages/1/permissions", r -> r.query().containsKey("cursor") ? status(400, "{}")
                : json("{\"results\":[],\"_links\":{\"next\":\"/wiki/api/v2/pages/1/permissions?cursor=c2\"}}"));

        Assertions.assertThrows(DataStoreCrawlingException.class, () -> crawl("", SCRIPT));
        Assertions.assertTrue(stored.isEmpty());
    }

    @Test
    public void test_a_member_listing_which_does_not_advance_fails_the_crawl() {
        server.on("/wiki/rest/api/group/gid-devs/membersByGroupId", r -> json("{\"results\":[" + account("acc-d1") + "]}"));
        pages("1");
        page("1", List.of(), "", grant("group", "gid-devs"));

        Assertions.assertThrows(DataStoreCrawlingException.class, () -> crawl("", SCRIPT));
        Assertions.assertTrue(stored.isEmpty());
    }

    @Test
    public void test_an_ancestor_listing_which_does_not_advance_fails_the_crawl() {
        pages("2");
        page("2", List.of(ancestor("1", "page")), "");
        permissions("pages/1");
        ancestors("pages/1", ancestor("1", "page"));

        Assertions.assertThrows(DataStoreCrawlingException.class, () -> crawl("", SCRIPT));
        Assertions.assertTrue(stored.isEmpty());
    }

    // ===== listings cut short and transient failures =====

    @Test
    public void test_a_content_listing_which_claims_more_after_an_empty_page_fails_the_crawl() {
        assertListingFails("{\"results\":[],\"_links\":{\"next\":\"/rest/api/search?cursor=c2\"}}");
    }

    @Test
    public void test_a_content_listing_with_a_next_link_without_a_cursor_fails_the_crawl() {
        assertListingFails("{\"results\":[" + content("1", "page") + "],\"_links\":{\"next\":\"/rest/api/search?start=1\"}}");
    }

    @Test
    public void test_a_content_listing_whose_cursor_does_not_advance_fails_the_crawl() {
        assertListingFails("{\"results\":[" + content("1", "page") + "],\"_links\":{\"next\":\"/rest/api/search?cursor=same\"}}");
    }

    @Test
    public void test_a_content_listing_without_results_fails_the_crawl() {
        assertListingFails("{}");
    }

    private void assertListingFails(final String body) {
        pages("1");
        page("1", List.of(), "");
        server.on("/wiki/rest/api/search", r -> isCommentSearch(r) ? results() : json(body));

        Assertions.assertThrows(DataStoreException.class, () -> crawl("", SCRIPT));
        Assertions.assertTrue(deleted.isEmpty(), deleted.toString());
    }

    @Test
    public void test_a_transient_failure_of_a_space_fails_the_crawl() {
        assertTransientFailure("/wiki/api/v2/spaces/100/permissions", 503);
    }

    @Test
    public void test_a_transient_failure_of_a_restriction_or_an_ancestor_listing_fails_the_crawl() {
        assertTransientFailure("/wiki/api/v2/pages/2/permissions", 500);
        assertTransientFailure("/wiki/api/v2/pages/2/ancestors", 429);
        assertTransientFailure("/wiki/api/v2/pages/1/permissions", 401);
        assertTransientFailure("/wiki/api/v2/pages/2/restriction-state", 503);
    }

    @Test
    public void test_a_transient_failure_of_a_group_or_its_members_fails_the_crawl() {
        assertTransientFailure("/wiki/rest/api/group/by-id", 503);
        assertTransientFailure("/wiki/rest/api/group/gid-devs/membersByGroupId", 502);
    }

    private void assertTransientFailure(final String path, final int status) {
        group("gid-devs", "devs", "acc-d1");
        pages("2");
        page("2", List.of(ancestor("1", "page")), "", grant("group", "gid-devs"));
        // the preflight is given no page to read the permissions of
        server.on("/wiki/api/v2/pages", r -> results());
        state("pages/1", "VIEW_RESTRICTED");
        server.on(path, r -> "1".equals(r.query().get("limit")) ? results()
                : new MockAtlassianServer.MockResponse(status, Map.of("Retry-After", "0"), "{}"));

        Assertions.assertThrows(RuntimeException.class, () -> crawl("default_permissions={role}auditor", SCRIPT));
        Assertions.assertTrue(stored.isEmpty(), stored.toString());
        Assertions.assertTrue(deleted.isEmpty(), deleted.toString());
    }

    // ===== preflight and deployment =====

    @Test
    public void test_preflight_fails_before_anything_is_stored() {
        pages("1");
        server.on("/wiki/api/v2/spaces/100/permissions", r -> status(403, "{}"));

        Assertions.assertThrows(DataStoreException.class, () -> crawl("", SCRIPT));
        Assertions.assertTrue(stored.isEmpty());
        Assertions.assertTrue(server.getRequests().stream().noneMatch(r -> r.path().equals("/wiki/rest/api/search")));
    }

    @Test
    public void test_data_center_does_not_expose_roles() {
        final DataStoreException e = Assertions.assertThrows(DataStoreException.class,
                () -> crawl("deployment=datacenter\nauth_type=pat\npat.token=t\nuser_name=username", SCRIPT, "Rowner"));

        Assertions.assertTrue(e.getMessage().contains("Cloud"), e.getMessage());
        Assertions.assertTrue(stored.isEmpty());
    }

    @Test
    public void test_user_name_is_required() {
        Assertions.assertThrows(DataStoreException.class, () -> crawl("user_name=", SCRIPT));
        Assertions.assertThrows(DataStoreException.class, () -> crawl("user_name=username", SCRIPT));
    }

    // ===== body =====

    @Test
    public void test_the_storage_format_is_indexed_as_text() {
        final String storage = "<h1>Title</h1><p>Hello <ac:link><ri:page ri:content-title=\"Secret Page\"/>"
                + "<ac:plain-text-link-body><![CDATA[link text]]></ac:plain-text-link-body></ac:link></p>"
                + "<ac:structured-macro ac:name=\"include\"><ac:parameter ac:name=\"\"><ac:link>"
                + "<ri:page ri:content-title=\"Restricted Page\"/></ac:link></ac:parameter></ac:structured-macro>"
                + "<ac:structured-macro ac:name=\"code\"><ac:plain-text-body><![CDATA[if (a < b && c > d) { run(\"<x>\"); }]]>"
                + "</ac:plain-text-body></ac:structured-macro><p>after <ac:link><ri:user ri:account-id=\"acc-u\"/></ac:link> end</p>";
        pages("1");
        page("1", List.of(), storage);
        comments("<p>a <![CDATA[comment]]></p>");
        crawl("", SCRIPT);

        final String body = (String) stored.get(0).get("content");
        for (final String text : List.of("Title", "Hello", "link text", "if (a < b && c > d) { run(\"<x>\"); }", "after", "end")) {
            Assertions.assertTrue(body.contains(text), text + " : " + body);
        }
        for (final String text : List.of("CDATA", "]]>", "ac:", "ri:", "Secret Page", "Restricted Page", "acc-u")) {
            Assertions.assertFalse(body.contains(text), text + " : " + body);
        }
        Assertions.assertTrue(((String) stored.get(0).get("comment")).contains("comment"));
        Assertions.assertTrue(server.getRequests()
                .stream()
                .filter(r -> r.path().equals("/wiki/rest/api/search"))
                .allMatch(r -> r.query().get("expand").contains("content.body.storage")
                        && !r.query().get("expand").contains("content.body.view")));
    }

    /** A page or a comment can come back without its body, for example when it was not expanded. */
    @Test
    public void test_a_missing_storage_body_is_indexed_as_empty_text() {
        page("1", List.of(), "");
        page("2", List.of(), "");
        page("3", List.of(), "");
        page("4", List.of(), "");
        assertMissingBodiesAreIndexed("storage", () -> crawl("", SCRIPT));
    }

    @Test
    public void test_a_missing_view_body_is_indexed_as_empty_text() {
        assertMissingBodiesAreIndexed("view", () -> crawl("", "url=content.view_url\ncontent=content.body\ncomment=content.comments"));
    }

    @Test
    public void test_a_missing_body_is_a_failure_when_content_exceptions_are_not_ignored() {
        final FessConfig original = ComponentUtil.getFessConfig();
        ComponentUtil
                .setFessConfig((FessConfig) Proxy.newProxyInstance(FessConfig.class.getClassLoader(), new Class<?>[] { FessConfig.class },
                        (proxy, method, args) -> "isCrawlerIgnoreContentException".equals(method.getName()) ? Boolean.FALSE
                                : method.invoke(original, args)));
        page("1", List.of(), "");
        page("2", List.of(), "");
        server.on("/wiki/rest/api/search",
                r -> isCommentSearch(r) ? results()
                        : results(withBody("1", "page", ",\"body\":{\"_expandable\":{}}"),
                                withBody("2", "page", ",\"body\":{\"storage\":{\"value\":\"text\"}}")));

        crawl("", SCRIPT);

        Assertions.assertEquals(1, stored.size());
        Assertions.assertEquals("text", stored.get(0).get("content").toString().trim());
    }

    /** A search result without its content has nothing to index or to name. */
    @Test
    public void test_a_result_without_content_is_skipped() {
        final String[] results = new String[41];
        Arrays.fill(results, "{\"content\":null}");
        results[40] = withBody("1", "page", ",\"body\":{\"view\":{\"value\":\"text\"}}");
        server.on("/wiki/rest/api/search",
                r -> isCommentSearch(r)
                        ? results("{\"content\":null}", withBody("2", "comment", ",\"body\":{\"view\":{\"value\":\"reply\"}}"))
                        : results(results));

        crawl("", "url=content.view_url\ncontent=content.body\ncomment=content.comments");

        Assertions.assertEquals(1, stored.size());
        Assertions.assertEquals("reply", stored.get(0).get("comment").toString().trim());
    }

    private void assertMissingBodiesAreIndexed(final String representation, final Runnable crawl) {
        server.on("/wiki/rest/api/search",
                r -> isCommentSearch(r) ? results(withBody("5", "comment", ",\"body\":{\"_expandable\":{}}"), withBody("6", "comment", ""))
                        : results(withBody("1", "page", ",\"body\":{\"" + representation + "\":{}}"),
                                withBody("2", "page", ",\"body\":{\"_expandable\":{}}"), withBody("3", "page", ""),
                                withBody("4", "page", ",\"body\":null,\"version\":null")));

        crawl.run();

        Assertions.assertEquals(4, stored.size());
        for (final Map<String, Object> data : stored) {
            Assertions.assertEquals("", data.get("content").toString().trim());
            Assertions.assertEquals("", data.get("comment").toString().trim());
        }
        Assertions.assertTrue(deleted.isEmpty());
    }

    private static String withBody(final String id, final String type, final String body) {
        return "{\"content\":{\"id\":\"" + id + "\",\"type\":\"" + type + "\",\"title\":\"T" + id
                + "\",\"space\":{\"id\":100,\"key\":\"SP\"}" + body + "}}";
    }

    @Test
    public void test_without_roles_nothing_changes() {
        server.on("/wiki/rest/api/search",
                r -> isCommentSearch(r) ? results()
                        : json("{\"results\":[{\"content\":{\"id\":\"1\",\"type\":\"page\",\"title\":\"T\",\"space\":{\"key\":\"SP\"},"
                                + "\"body\":{\"view\":{\"value\":\"rendered\"}}}}],\"_links\":{}}"));
        crawl("", "url=content.view_url\ncontent=content.body");

        Assertions.assertEquals(1, stored.size());
        Assertions.assertTrue(server.getRequests().stream().noneMatch(r -> r.path().contains("/api/v2/")));
        Assertions.assertTrue(server.getRequests().stream().anyMatch(r -> r.query().get("expand").contains("content.body.view")));
        Assertions.assertFalse(lastParams.containsKey("keep_expires_docs"));
    }

    @Test
    public void test_roles_make_the_sweep_remove_expired_documents() {
        pages("1");
        page("1", List.of(), "");
        crawl("", SCRIPT);

        Assertions.assertEquals("false", lastParams.getAsString("keep_expires_docs"));
    }

    // ===== fixtures =====

    private static boolean isCommentSearch(final MockAtlassianServer.RecordedRequest request) {
        return request.query().getOrDefault("cql", "").contains("type=\"comment\"");
    }

    private static MockAtlassianServer.MockResponse results(final String... items) {
        return json("{\"results\":[" + String.join(",", items) + "],\"_links\":{}}");
    }

    private final Map<String, String> storageById = new ConcurrentHashMap<>();

    private String commentBody;

    private void comments(final String storage) {
        commentBody = storage;
    }

    private static String escape(final String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private String content(final String id, final String type) {
        return "{\"content\":{\"id\":\"" + id + "\",\"type\":\"" + type + "\",\"title\":\"T" + id
                + "\",\"space\":{\"id\":100,\"key\":\"SP\"},\"body\":{\"storage\":{\"value\":\""
                + escape(storageById.getOrDefault(id, "text")) + "\"}}}}";
    }

    private void contents(final String... items) {
        server.on("/wiki/rest/api/search",
                r -> isCommentSearch(r)
                        ? commentBody == null ? results()
                                : results("{\"content\":{\"id\":\"c\",\"body\":{\"storage\":{\"value\":\"" + escape(commentBody) + "\"}}}}")
                        : results(items));
    }

    private void pages(final String... ids) {
        contents(Arrays.stream(ids).map(id -> content(id, "page")).toArray(String[]::new));
        this.pageIds = ids;
    }

    private String[] pageIds;

    private void page(final String id, final List<String> ancestors, final String storage, final String... grants) {
        if (!storage.isEmpty()) {
            storageById.put(id, storage);
            pages(pageIds);
        }
        permissions("pages/" + id, grants);
        ancestors("pages/" + id, ancestors.toArray(String[]::new));
        for (final String ancestor : ancestors) {
            final String[] parts = ancestor.split("\"");
            final String key = parts[7] + "s/" + parts[3];
            permissions(key);
            ancestors(key);
        }
    }

    private void permissions(final String content, final String... grants) {
        server.on("/wiki/api/v2/" + content + "/permissions", r -> results(grants));
        state(content, grants.length == 0 ? "OPEN" : "VIEW_RESTRICTED");
    }

    private void state(final String content, final String state) {
        server.on("/wiki/api/v2/" + content + "/restriction-state", r -> json("{\"state\":\"" + state + "\"}"));
    }

    private void ancestors(final String content, final String... ancestors) {
        server.on("/wiki/api/v2/" + content + "/ancestors", r -> results(ancestors));
    }

    private static String ancestor(final String id, final String type) {
        return "{\"id\":\"" + id + "\",\"type\":\"" + type + "\"}";
    }

    private static String grant(final String type, final String id) {
        return "{\"operation\":\"read\",\"principal\":{\"principalType\":\"" + type + "\",\"principalId\":\"" + id + "\"}}";
    }

    private static String update(final String type, final String id) {
        return grant(type, id).replace("\"read\"", "\"update\"");
    }

    private static String spaceGrant(final String type, final String id, final String key, final String targetType) {
        return "{\"principal\":{\"type\":\"" + type + "\",\"id\":\"" + id + "\"},\"operation\":{\"key\":\"" + key + "\",\"targetType\":\""
                + targetType + "\"}}";
    }

    private void space(final String... grants) {
        server.on("/wiki/api/v2/spaces/100/permissions", r -> results(grants));
    }

    private static String account(final String id) {
        return "{\"accountId\":\"" + id + "\",\"accountType\":\"atlassian\",\"email\":\"" + id + "@example.com\"}";
    }

    private void group(final String id, final String name, final String... members) {
        groups.put(id, name);
        server.on("/wiki/rest/api/group/by-id", r -> json(
                "{\"type\":\"group\",\"id\":\"" + r.query().get("id") + "\",\"name\":\"" + groups.get(r.query().get("id")) + "\"}"));
        server.on("/wiki/rest/api/group/" + id + "/membersByGroupId",
                r -> json("{\"results\":[" + ("0".equals(r.query().get("start"))
                        ? Arrays.stream(members).map(ConfluencePermissionSyncTest::account).collect(Collectors.joining(","))
                        : "") + "]}"));
    }

    private final Map<String, String> groups = new ConcurrentHashMap<>();

    private void crawl(final String parameters, final String script) {
        crawl(parameters, script, new String[0]);
    }

    private void crawl(final String parameters, final String script, final String... configPermissions) {
        final Map<String, String> values = new LinkedHashMap<>();
        values.put("home", server.getBaseUrl());
        values.put("deployment", "cloud");
        values.put("auth_type", "basic");
        values.put("basic.username", "admin");
        values.put("basic.password", "secret");
        values.put("retry_max", "0");
        values.put("user_name", "email");
        for (final String line : parameters.split("\n")) {
            final int pos = line.indexOf('=');
            if (pos > 0) {
                values.put(line.substring(0, pos), line.substring(pos + 1));
            }
        }
        final DataConfig dataConfig = new DataConfig();
        dataConfig.setId("test");
        dataConfig.setName("test");
        dataConfig.setBoost(1.0f);
        dataConfig.setPermissions(configPermissions);
        dataConfig.setHandlerParameter(
                values.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining("\n")));
        dataConfig.setHandlerScript(script);
        final ConfluenceDataStore dataStore = new ConfluenceDataStore() {
            // not annotated, so that the test still compiles against a data store which never deletes
            protected long deleteDocumentByQuery(final QueryBuilder queryBuilder) {
                deleted.add(queryBuilder.toString());
                return 1L;
            }
        };
        lastParams = new DataStoreParams();
        dataStore.store(dataConfig, new IndexUpdateCallback() {
            @Override
            public void store(final DataStoreParams params, final Map<String, Object> dataMap) {
                stored.add(dataMap);
            }

            @Override
            public long getExecuteTime() {
                return 0;
            }

            @Override
            public long getDocumentSize() {
                return stored.size();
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

    private static String groupRole(final String name) {
        return ComponentUtil.getSystemHelper().getSearchRoleByGroup(name);
    }

    private static String userRole(final String name) {
        return ComponentUtil.getSystemHelper().getSearchRoleByUser(name);
    }

    private static List<String> sorted(final String... values) {
        return Arrays.stream(values).sorted().toList();
    }

    private static List<String> sorted(final List<String> values) {
        return values.stream().sorted().toList();
    }
}
