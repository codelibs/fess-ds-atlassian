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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.codelibs.fess.crawler.filter.UrlFilter;
import org.codelibs.fess.ds.atlassian.api.confluence.ConfluenceClient;
import org.codelibs.fess.ds.atlassian.api.confluence.domain.Content;
import org.codelibs.fess.ds.atlassian.api.jira.JiraClient;
import org.codelibs.fess.ds.atlassian.api.jira.domain.Issue;
import org.codelibs.fess.ds.callback.IndexUpdateCallback;
import org.codelibs.fess.entity.DataStoreParams;
import org.codelibs.fess.opensearch.config.exentity.DataConfig;
import org.codelibs.fess.util.ComponentUtil;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

/**
 * A stopped crawl must process nothing more and must not request further pages.
 */
public class StopCrawlTest extends UnitDsTestCase {

    @Override
    protected String prepareConfigFile() {
        return "test_app.xml";
    }

    @Override
    protected boolean isSuppressTestCaseTransaction() {
        return true;
    }

    @Override
    public void setUp(final TestInfo testInfo) throws Exception {
        super.setUp(testInfo);
        ComponentUtil.register(new UrlFilter() {
            @Override
            public void init(final String sessionId) {
                // no-op
            }

            @Override
            public boolean match(final String url) {
                return true;
            }

            @Override
            public void addInclude(final String urlPattern) {
                // no-op
            }

            @Override
            public void addExclude(final String urlPattern) {
                // no-op
            }

            @Override
            public void processUrl(final String url) {
                // no-op
            }

            @Override
            public void clear() {
                // no-op
            }
        }, UrlFilter.class.getCanonicalName());
    }

    /** Runs the tasks on the calling thread, so a stop takes effect before the next item is handed over. */
    private static ExecutorService newDirectExecutor() {
        return new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<Runnable>()) {
            @Override
            public void execute(final Runnable command) {
                command.run();
            }
        };
    }

    private static DataStoreParams params(final String home) {
        final DataStoreParams p = new DataStoreParams();
        p.put("home", home);
        p.put("deployment", "cloud");
        p.put("auth_type", "basic");
        p.put("basic.username", "user");
        p.put("basic.password", "pass");
        p.put("read_interval", "0");
        return p;
    }

    @Test
    public void test_jira_stop_ends_the_listing() throws Exception {
        final List<String> processed = new ArrayList<>();
        try (MockAtlassianServer server = new MockAtlassianServer().start()) {
            server.on("/rest/api/3/search/jql",
                    req -> MockAtlassianServer.json("{\"issues\":[{\"id\":\"1\",\"key\":\"ABC-1\",\"fields\":{\"summary\":\"S\"}},"
                            + "{\"id\":\"2\",\"key\":\"ABC-2\",\"fields\":{\"summary\":\"S\"}}],\"nextPageToken\":\"T"
                            + server.getRequests().size() + "\",\"isLast\":" + (server.getRequests().size() > 1) + "}"));

            final JiraDataStore dataStore = new JiraDataStore() {
                @Override
                protected ExecutorService newFixedThreadPool(final int nThreads) {
                    return newDirectExecutor();
                }

                @Override
                protected void processIssue(final DataConfig dataConfig, final IndexUpdateCallback callback,
                        final Map<String, Object> configMap, final DataStoreParams paramMap, final Map<String, String> scriptMap,
                        final Map<String, Object> defaultDataMap, final JiraClient client, final Issue issue) {
                    processed.add(issue.getKey());
                    stop();
                }
            };

            dataStore.storeData(new DataConfig(), null, params(server.getBaseUrl()), new HashMap<>(), new HashMap<>());

            Assertions.assertEquals(List.of("ABC-1"), processed);
            Assertions.assertEquals(1, server.getRequests().size());
        }
    }

    @Test
    public void test_confluence_stop_ends_the_listing() throws Exception {
        final List<String> processed = new ArrayList<>();
        try (MockAtlassianServer server = new MockAtlassianServer().start()) {
            server.on("/wiki/rest/api/search", req -> {
                final String next = req.query().get("cursor") == null ? "{\"next\":\"/rest/api/search?cursor=CUR2&limit=2\"}" : "{}";
                return MockAtlassianServer.json("{\"results\":[{\"content\":{\"id\":\"1\",\"title\":\"P1\"}},"
                        + "{\"content\":{\"id\":\"2\",\"title\":\"P2\"}}],\"_links\":" + next + "}");
            });

            final ConfluenceDataStore dataStore = new ConfluenceDataStore() {
                @Override
                protected ExecutorService newFixedThreadPool(final int nThreads) {
                    return newDirectExecutor();
                }

                @Override
                protected void processContent(final DataConfig dataConfig, final IndexUpdateCallback callback,
                        final Map<String, Object> configMap, final DataStoreParams paramMap, final Map<String, String> scriptMap,
                        final Map<String, Object> defaultDataMap, final ConfluenceClient client, final Content content) {
                    processed.add(content.getTitle());
                    stop();
                }
            };

            dataStore.storeData(new DataConfig(), null, params(server.getBaseUrl()), new HashMap<>(), new HashMap<>());

            Assertions.assertEquals(List.of("P1"), processed);
            Assertions.assertEquals(1, server.getRequests().size());
        }
    }
}
