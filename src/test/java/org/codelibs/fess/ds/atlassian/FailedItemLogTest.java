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
import java.util.function.Consumer;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.codelibs.fess.app.service.FailureUrlService;
import org.codelibs.fess.crawler.exception.CrawlingAccessException;
import org.codelibs.fess.ds.atlassian.api.confluence.ConfluenceClient;
import org.codelibs.fess.ds.atlassian.api.confluence.content.GetContentsRequest;
import org.codelibs.fess.ds.atlassian.api.confluence.domain.Content;
import org.codelibs.fess.ds.atlassian.api.jira.JiraClient;
import org.codelibs.fess.ds.atlassian.api.jira.domain.Issue;
import org.codelibs.fess.ds.callback.IndexUpdateCallback;
import org.codelibs.fess.entity.DataStoreParams;
import org.codelibs.fess.helper.CrawlerStatsHelper;
import org.codelibs.fess.helper.SystemHelper;
import org.codelibs.fess.opensearch.config.exentity.CrawlingConfig;
import org.codelibs.fess.opensearch.config.exentity.DataConfig;
import org.codelibs.fess.opensearch.config.exentity.FailureUrl;
import org.codelibs.fess.util.ComponentUtil;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

import com.fasterxml.jackson.databind.ObjectMapper;

/** What the data stores log about an item that could not be processed. */
public class FailedItemLogTest extends UnitDsTestCase {

    private static final String HOME = "https://atlassian.example.com";

    private final List<String> failureUrls = new ArrayList<>();

    @Override
    protected boolean isSuppressTestCaseTransaction() {
        return true;
    }

    @Override
    public void setUp(TestInfo testInfo) throws Exception {
        super.setUp(testInfo);
        ComponentUtil.register(new SystemHelper(), "systemHelper");
        final CrawlerStatsHelper crawlerStatsHelper = new CrawlerStatsHelper();
        crawlerStatsHelper.init();
        ComponentUtil.register(crawlerStatsHelper, "crawlerStatsHelper");
        ComponentUtil.register(new FailureUrlService() {
            @Override
            public FailureUrl store(final CrawlingConfig crawlingConfig, final String errorName, final String url, final Throwable e) {
                failureUrls.add(url);
                return null;
            }
        }, FailureUrlService.class.getCanonicalName());
    }

    @Test
    public void test_processContent_logs_the_url_of_a_failed_content_and_none_of_its_values() throws Exception {
        final ConfluenceDataStore dataStore = new ConfluenceDataStore() {
            @Override
            public String getExtractedTextFromHtml(final String body) {
                return "";
            }

            @Override
            protected String getContentComments(final Content content, final ConfluenceClient client) {
                return "";
            }
        };
        final Content content = GetContentsRequest
                .parseResponse("{\"results\":[{\"content\":{\"id\":\"1\",\"title\":\"T\",\"body\":{\"view\":{\"value\":\"\"}}}}]}")
                .getContents()
                .get(0);
        try (ConfluenceClient client = new ConfluenceClient(new DataConfig(), params())) {
            assertLogsTheUrlOnly(ConfluenceDataStore.class, "https://atlassian.example.com/pages/viewpage.action?pageId=1",
                    callback -> dataStore.processContent(new DataConfig(), callback, configMap(), params(), new HashMap<>(),
                            documentValues(), client, content));
        }
    }

    @Test
    public void test_processIssue_logs_the_url_of_a_failed_issue_and_none_of_its_values() throws Exception {
        final JiraDataStore dataStore = new JiraDataStore() {
            @Override
            protected String getIssueDescription(final Issue issue) {
                return "";
            }

            @Override
            protected String getIssueComments(final Issue issue, final JiraClient client) {
                return "";
            }
        };
        final Issue issue = new ObjectMapper().readValue(
                "{\"id\":\"1\",\"key\":\"ABC-1\",\"fields\":{\"summary\":\"S\",\"updated\":\"2026-08-01T00:00:00.000Z\"}}", Issue.class);
        try (JiraClient client = new JiraClient(new DataConfig(), params())) {
            assertLogsTheUrlOnly(JiraDataStore.class, "https://atlassian.example.com/browse/ABC-1", callback -> dataStore
                    .processIssue(new DataConfig(), callback, configMap(), params(), new HashMap<>(), documentValues(), client, issue));
        }
    }

    /** Fails the store of one item in both ways and checks the single warning of each. */
    private void assertLogsTheUrlOnly(final Class<?> dataStoreClass, final String url, final Consumer<IndexUpdateCallback> process) {
        final Map<RuntimeException, String> failures = Map.of(new IllegalStateException("rejected"), "Failed to process : ",
                new CrawlingAccessException("not accessible"), "Crawling Access Exception at : ");
        failures.forEach((failure, prefix) -> {
            failureUrls.clear();
            final List<LogEvent> warnings = captureWarnings(dataStoreClass, () -> process.accept(throwingCallback(failure)));

            Assertions.assertEquals(1, warnings.size());
            Assertions.assertEquals(prefix + url, warnings.get(0).getMessage().getFormattedMessage());
            Assertions.assertSame(failure, warnings.get(0).getThrown());
            Assertions.assertEquals(List.of(url), failureUrls);
        });
    }

    private static List<LogEvent> captureWarnings(final Class<?> clazz, final Runnable action) {
        final List<LogEvent> events = new ArrayList<>();
        final Logger target = (Logger) LogManager.getLogger(clazz);
        final AbstractAppender appender = new AbstractAppender("FailedItemLogTest", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(final LogEvent event) {
                if (event.getLevel().isMoreSpecificThan(Level.WARN)) {
                    events.add(event.toImmutable());
                }
            }
        };
        appender.start();
        target.addAppender(appender);
        try {
            action.run();
        } finally {
            target.removeAppender(appender);
            appender.stop();
        }
        return events;
    }

    private static DataStoreParams params() {
        final DataStoreParams paramMap = new DataStoreParams();
        paramMap.put("home", HOME);
        paramMap.put("deployment", "datacenter");
        paramMap.put("auth_type", "basic");
        paramMap.put("basic.username", "user");
        paramMap.put("basic.password", "pass");
        return paramMap;
    }

    private static Map<String, Object> configMap() {
        return Map.of("ignore_error", Boolean.TRUE);
    }

    /** Values that end up in the data map of the document. */
    private static Map<String, Object> documentValues() {
        return Map.of("content", "SECRET-MARKER");
    }

    private static IndexUpdateCallback throwingCallback(final RuntimeException failure) {
        return new IndexUpdateCallback() {
            @Override
            public void store(final DataStoreParams paramMap, final Map<String, Object> dataMap) {
                Assertions.assertEquals("SECRET-MARKER", dataMap.get("content"));
                throw failure;
            }

            @Override
            public long getExecuteTime() {
                return 0;
            }

            @Override
            public long getDocumentSize() {
                return 0;
            }

            @Override
            public void commit() {
                // no-op
            }
        };
    }
}
