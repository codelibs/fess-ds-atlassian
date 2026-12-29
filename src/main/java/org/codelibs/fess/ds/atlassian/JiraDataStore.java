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

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.codelibs.core.exception.InterruptedRuntimeException;
import org.codelibs.core.lang.StringUtil;
import org.codelibs.fess.Constants;
import org.codelibs.fess.app.service.FailureUrlService;
import org.codelibs.fess.crawler.exception.CrawlingAccessException;
import org.codelibs.fess.crawler.exception.MultipleCrawlingAccessException;
import org.codelibs.fess.crawler.filter.UrlFilter;
import org.codelibs.fess.ds.atlassian.api.Deployment;
import org.codelibs.fess.ds.atlassian.api.TransientAccessException;
import org.codelibs.fess.ds.atlassian.api.jira.JiraClient;
import org.codelibs.fess.ds.atlassian.api.jira.domain.Comment;
import org.codelibs.fess.ds.atlassian.api.jira.domain.Issue;
import org.codelibs.fess.ds.atlassian.api.paging.ListingCutShortException;
import org.codelibs.fess.ds.atlassian.permission.UserName;
import org.codelibs.fess.ds.callback.IndexUpdateCallback;
import org.codelibs.fess.entity.DataStoreParams;
import org.codelibs.fess.exception.DataStoreCrawlingException;
import org.codelibs.fess.exception.DataStoreException;
import org.codelibs.fess.helper.CrawlerStatsHelper;
import org.codelibs.fess.helper.CrawlerStatsHelper.StatsAction;
import org.codelibs.fess.helper.CrawlerStatsHelper.StatsKeyObject;
import org.codelibs.fess.helper.PermissionHelper;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.opensearch.config.exentity.DataConfig;
import org.codelibs.fess.util.ComponentUtil;
import org.codelibs.fesen.opensearch.index.query.QueryBuilder;
import org.codelibs.fesen.opensearch.index.query.QueryBuilders;

/**
 * Data store implementation for crawling JIRA issues.
 * Retrieves issues and their comments from JIRA instances and indexes them in
 * Fess.
 */
public class JiraDataStore extends AtlassianDataStore {

    /** Logger instance for this class. */
    private static final Logger logger = LogManager.getLogger(JiraDataStore.class);

    // scripts
    /** Script variable name for issue data. */
    protected static final String ISSUE = "issue";

    /** Script variable name for issue summary. */
    protected static final String ISSUE_SUMMARY = "summary";

    /** Script variable name for issue description. */
    protected static final String ISSUE_DESCRIPTION = "description";

    /** Script variable name for issue comments. */
    protected static final String ISSUE_COMMENTS = "comments";

    /** Script variable name for issue last modified date. */
    protected static final String ISSUE_LAST_MODIFIED = "last_modified";

    /** Script variable name for issue view URL. */
    protected static final String ISSUE_VIEW_URL = "view_url";

    /** Script variable name for the roles of those who may read the issue. */
    protected static final String ISSUE_ROLES = "roles";

    /** Parameter key for what a user of Fess is called. */
    protected static final String USER_NAME = "user_name";

    /** Parameter key for the permissions added to every document. */
    protected static final String DEFAULT_PERMISSIONS = "default_permissions";

    /** Parameter key for the permissions added to the documents which anyone may read. */
    protected static final String PUBLIC_PERMISSIONS = "public_permissions";

    /** Parameter key for the maximum number of users and groups of an issue with a security level. */
    protected static final String MAX_PERMISSIONS = "max_permissions";

    private static final String KEEP_EXPIRES_DOCS = "keep_expires_docs";

    /** The script value which holds the roles; the permissions are read only when a script refers to it. */
    private static final String ROLES_VALUE = ISSUE + "." + ISSUE_ROLES;

    private static final String PERMISSIONS = "permissions";

    /**
     * Default constructor.
     */
    public JiraDataStore() {
    }

    @Override
    protected String getName() {
        return this.getClass().getSimpleName();
    }

    @Override
    public void store(final DataConfig config, final IndexUpdateCallback callback, final DataStoreParams initParamMap) {
        // Documents which are no longer stored, such as those of issues which dropped out of the listing or may not be read
        // any more, would keep their old roles until they expire, so the sweep removes expired documents as well.
        if (usesRoles(config.getHandlerScriptMap()) && !config.getHandlerParameterMap().containsKey(KEEP_EXPIRES_DOCS)) {
            initParamMap.put(KEEP_EXPIRES_DOCS, Constants.FALSE);
        }
        super.store(config, callback, initParamMap);
    }

    @Override
    protected void storeData(final DataConfig dataConfig, final IndexUpdateCallback callback, final DataStoreParams paramMap,
            final Map<String, String> scriptMap, final Map<String, Object> defaultDataMap) {
        final Map<String, Object> configMap = createConfigMap(paramMap);

        if (logger.isDebugEnabled()) {
            logger.debug("configMap: {}", configMap);
        }

        final ExecutorService executorService = newFixedThreadPool(getNumberOfThreads(paramMap));
        // processIssue runs on a pool thread, so an abort (ignore_error=false) it throws would
        // otherwise be swallowed by the executor. Capture the first one and rethrow it here so
        // the crawl actually stops instead of merely logging an uncaught exception in the pool.
        final AtomicReference<DataStoreCrawlingException> abortException = new AtomicReference<>();

        try (final JiraClient client = createClient(dataConfig, paramMap)) {
            // before anything is stored, so that a crawl which cannot read the permissions stores nothing
            final JiraPermissions permissions = usesRoles(scriptMap) ? createPermissions(client, paramMap, defaultDataMap) : null;
            if (permissions != null) {
                configMap.put(PERMISSIONS, permissions);
            }
            final String[] fields = permissions == null ? new String[] { "summary", "description", "updated" }
                    : JiraPermissions.withPermissionFields("summary", "description", "updated");
            try {
                client.getIssues(client.getJql(), fields, issue -> {
                    // with permissions, a failure which aborts the crawl ends the listing
                    if (!alive || permissions != null && abortException.get() != null) {
                        throw new CrawlStoppedException();
                    }
                    executorService.execute(() -> {
                        try {
                            processIssue(dataConfig, callback, configMap, paramMap, scriptMap, defaultDataMap, client, issue);
                        } catch (final DataStoreCrawlingException e) {
                            abortException.compareAndSet(null, e);
                        }
                    });
                });
            } catch (final CrawlStoppedException e) {
                logger.info("The crawl was stopped.");
            }

            if (logger.isDebugEnabled()) {
                logger.debug("Shutting down thread executor.");
            }
            executorService.shutdown();
            // Wait for the pool to actually drain. A single request can now occupy a worker for
            // minutes -- five attempts at up to the read timeout plus exponential backoff -- and
            // for as long as the server asks when it supplies Retry-After. Giving up after one
            // 60-second window would let the finally block interrupt a worker that is correctly
            // waiting out a rate limit, losing the document (and, under ignore_error=false,
            // turning a transient 429 into a whole-crawl failure). The message stays as a
            // periodic progress signal.
            while (!executorService.awaitTermination(60, TimeUnit.SECONDS)) {
                logger.warn("Waiting for crawler tasks to finish. Retries and rate-limit backoff can take minutes.");
            }
        } catch (final InterruptedException e) {
            throw new InterruptedRuntimeException(e);
        } finally {
            executorService.shutdownNow();
        }

        final DataStoreCrawlingException aborted = abortException.get();
        if (aborted != null) {
            throw aborted;
        }
    }

    /**
     * Creates a JIRA client with the given parameters.
     *
     * @param dataConfig the data configuration
     * @param paramMap the data store parameters
     * @return the configured JIRA client
     */
    protected JiraClient createClient(final DataConfig dataConfig, final DataStoreParams paramMap) {
        return new JiraClient(dataConfig, paramMap);
    }

    /**
     * Processes a single JIRA issue and indexes it.
     *
     * @param dataConfig     the data configuration
     * @param callback       the index update callback
     * @param configMap      the configuration map
     * @param paramMap       the parameter map
     * @param scriptMap      the script map
     * @param defaultDataMap the default data map
     * @param client         the JIRA client
     * @param issue          the issue to process
     */
    protected void processIssue(final DataConfig dataConfig, final IndexUpdateCallback callback, final Map<String, Object> configMap,
            final DataStoreParams paramMap, final Map<String, String> scriptMap, final Map<String, Object> defaultDataMap,
            final JiraClient client, final Issue issue) {
        final CrawlerStatsHelper crawlerStatsHelper = ComponentUtil.getCrawlerStatsHelper();
        final Map<String, Object> dataMap = new HashMap<>(defaultDataMap);
        final String url = getIssueViewUrl(issue, client);
        final StatsKeyObject statsKey = new StatsKeyObject(url);
        // paramMap is shared across worker threads; putting the per-issue stats key directly on it
        // would let concurrent threads overwrite each other's key. Store it on a thread-local copy
        // instead so callback.store() still receives it without the race.
        final DataStoreParams localParams = paramMap.newInstance();
        localParams.put(Constants.CRAWLER_STATS_KEY, statsKey);
        try {
            crawlerStatsHelper.begin(statsKey);

            final UrlFilter urlFilter = (UrlFilter) configMap.get(URL_FILTER);
            if (urlFilter != null && !urlFilter.match(url)) {
                if (logger.isDebugEnabled()) {
                    logger.debug("Not matched: {}", url);
                }
                crawlerStatsHelper.discard(statsKey);
                return;
            }

            final JiraPermissions permissions = (JiraPermissions) configMap.get(PERMISSIONS);
            List<String> roles = null;
            if (permissions != null) {
                final JiraPermissions.Decision decision = permissions.decide(issue);
                if (decision.skipReason() != null || decision.roles().isEmpty()) {
                    final String reason = decision.skipReason() != null ? decision.skipReason() : "nobody is allowed to read it";
                    logger.info("Skipped {} because {}.", url, reason);
                    // an earlier crawl may have indexed it with the permissions it had then
                    deleteDocument(dataConfig, getDocumentUrl(scriptMap, paramMap, url));
                    crawlerStatsHelper.discard(statsKey);
                    return;
                }
                roles = decision.roles();
            }

            logger.info("Crawling URL: {}", url);

            final Map<String, Object> resultMap = new LinkedHashMap<>(defaultDataMap);
            final Map<String, Object> issueMap = new HashMap<>();

            issueMap.put(ISSUE_SUMMARY, issue.getFields().getSummary());
            issueMap.put(ISSUE_DESCRIPTION, getIssueDescription(issue));
            issueMap.put(ISSUE_COMMENTS,
                    permissions == null ? getIssueComments(issue, client) : getPublicComments(issue, client, permissions));
            issueMap.put(ISSUE_LAST_MODIFIED, getIssueLastModified(issue));
            issueMap.put(ISSUE_VIEW_URL, url);
            if (roles != null) {
                issueMap.put(ISSUE_ROLES, new ArrayList<>(roles));
            }
            resultMap.put(ISSUE, issueMap);

            crawlerStatsHelper.record(statsKey, StatsAction.PREPARED);

            if (logger.isDebugEnabled()) {
                logger.debug("issueMap: {}", issueMap);
            }

            final String scriptType = getScriptType(paramMap);
            for (final Map.Entry<String, String> entry : scriptMap.entrySet()) {
                final Object convertValue = convertValue(scriptType, entry.getValue(), resultMap);
                if (convertValue != null) {
                    dataMap.put(entry.getKey(), convertValue);
                }
            }

            crawlerStatsHelper.record(statsKey, StatsAction.EVALUATED);

            if (logger.isDebugEnabled()) {
                logger.debug("dataMap: {}", dataMap);
            }

            if (dataMap.get("url") instanceof String statsUrl) {
                statsKey.setUrl(statsUrl);
            }

            callback.store(localParams, dataMap);
            crawlerStatsHelper.record(statsKey, StatsAction.FINISHED);
        } catch (final TransientAccessException | ListingCutShortException e) {
            // skipping the issue would let the sweep remove its document
            throw new DataStoreCrawlingException(url, e.getMessage(), e, true);
        } catch (final CrawlingAccessException e) {
            logger.warn("Crawling Access Exception at : {}", url, e);

            Throwable target = e;
            if (target instanceof MultipleCrawlingAccessException) {
                final Throwable[] causes = ((MultipleCrawlingAccessException) target).getCauses();
                if (causes.length > 0) {
                    target = causes[causes.length - 1];
                }
            }

            String errorName;
            final Throwable cause = target.getCause();
            if (cause != null) {
                errorName = cause.getClass().getCanonicalName();
            } else {
                errorName = target.getClass().getCanonicalName();
            }

            final FailureUrlService failureUrlService = ComponentUtil.getComponent(FailureUrlService.class);
            failureUrlService.store(dataConfig, errorName, url, target);
            crawlerStatsHelper.record(statsKey, StatsAction.ACCESS_EXCEPTION);
            if (Boolean.FALSE.equals(configMap.get(IGNORE_ERROR))) {
                throw new DataStoreCrawlingException(url, "Failed to process " + url, target, true);
            }
        } catch (final Throwable t) {
            logger.warn("Failed to process : {}", url, t);
            final FailureUrlService failureUrlService = ComponentUtil.getComponent(FailureUrlService.class);
            failureUrlService.store(dataConfig, t.getClass().getCanonicalName(), url, t);
            crawlerStatsHelper.record(statsKey, StatsAction.EXCEPTION);
            if (Boolean.FALSE.equals(configMap.get(IGNORE_ERROR))) {
                throw new DataStoreCrawlingException(url, "Failed to process " + url, t, true);
            }
        } finally {
            crawlerStatsHelper.done(statsKey);
        }
    }

    private String getPublicComments(final Issue issue, final JiraClient client, final JiraPermissions permissions) {
        final StringBuilder sb = new StringBuilder();
        client.getComments(issue.getId(), permissions.getCommentExpand(), comment -> {
            // a comment only some readers of the issue may read would be found by all of them
            if (permissions.isPublicComment(issue, comment)) {
                sb.append("\n\n");
                sb.append(getCommentBodyText(comment));
            }
        });
        return sb.toString();
    }

    private static boolean usesRoles(final Map<String, String> scriptMap) {
        return scriptMap.values().stream().anyMatch(value -> value != null && value.contains(ROLES_VALUE));
    }

    private JiraPermissions createPermissions(final JiraClient client, final DataStoreParams paramMap,
            final Map<String, Object> defaultDataMap) {
        final boolean cloud = client.getEndpointStrategy().getDeployment() == Deployment.CLOUD;
        final List<UserName> accepted = List.of(UserName.EMAIL, cloud ? UserName.ACCOUNT_ID : UserName.USERNAME);
        final String names = cloud ? "email or account_id" : "username or email";
        final String value = paramMap.getAsString(USER_NAME, StringUtil.EMPTY).trim();
        if (value.isEmpty()) {
            throw new DataStoreException(
                    USER_NAME + " is required when a script uses " + ROLES_VALUE + ": " + names + ", whichever names your Fess users.");
        }
        final UserName userName = accepted.stream()
                .filter(name -> name.name().equalsIgnoreCase(value))
                .findFirst()
                .orElseThrow(() -> new DataStoreException(USER_NAME + " must be " + names + ": " + value));
        final List<String> defaultRoles = toRoles(paramMap, DEFAULT_PERMISSIONS);
        final List<String> publicRoles = toRoles(paramMap, PUBLIC_PERMISSIONS);
        final List<String> configRoles = getConfigRoles(defaultDataMap);
        final Set<String> guestRoles = new LinkedHashSet<>(defaultRoles);
        guestRoles.addAll(configRoles);
        guestRoles.retainAll(ComponentUtil.getFessConfig().getSearchGuestRoleList());
        if (!guestRoles.isEmpty()) {
            logger.warn(
                    "{} holds the guest role(s) {}, so anonymous searches find the issues. Remove {role}guest from the "
                            + "Permissions of the crawl config (and from {}) to restrict the issues to those who may read them.",
                    ROLES_VALUE, guestRoles, DEFAULT_PERMISSIONS);
        }
        // an issue which is not listed is removed by the stale document sweep
        client.requireCompleteListings();
        final JiraPermissions permissions =
                new JiraPermissions(client, userName, defaultRoles, publicRoles, configRoles, getIntParam(paramMap, MAX_PERMISSIONS, 1000));
        permissions.preflight();
        return permissions;
    }

    @SuppressWarnings("unchecked")
    private static List<String> getConfigRoles(final Map<String, Object> defaultDataMap) {
        return defaultDataMap.get(ComponentUtil.getFessConfig().getIndexFieldRole()) instanceof final List<?> roles ? (List<String>) roles
                : List.of();
    }

    private static List<String> toRoles(final DataStoreParams paramMap, final String name) {
        final PermissionHelper permissionHelper = ComponentUtil.getPermissionHelper();
        return Arrays.stream(paramMap.getAsString(name, StringUtil.EMPTY).split(","))
                .map(String::trim)
                .filter(StringUtil::isNotBlank)
                .map(permission -> {
                    final String role = permissionHelper.encode(permission);
                    if (StringUtil.isBlank(role)) {
                        throw new DataStoreException(name + " has an entry which is not a permission: " + permission);
                    }
                    return role;
                })
                .toList();
    }

    /** The URL the script gives the document of an issue, which is its view URL unless the script changes it. */
    private String getDocumentUrl(final Map<String, String> scriptMap, final DataStoreParams paramMap, final String viewUrl) {
        final String template = scriptMap.get(ComponentUtil.getFessConfig().getIndexFieldUrl());
        if (template != null) {
            final Map<String, Object> issueMap = new HashMap<>();
            issueMap.put(ISSUE_VIEW_URL, viewUrl);
            final Map<String, Object> resultMap = new LinkedHashMap<>();
            resultMap.put(ISSUE, issueMap);
            if (convertValue(getScriptType(paramMap), template, resultMap) instanceof final String url && StringUtil.isNotBlank(url)) {
                return url;
            }
        }
        return viewUrl;
    }

    /**
     * Drops the document this data configuration indexed for an issue which is no longer indexed.
     *
     * @param dataConfig the data configuration
     * @param url the URL of the document
     */
    protected void deleteDocument(final DataConfig dataConfig, final String url) {
        final FessConfig fessConfig = ComponentUtil.getFessConfig();
        try {
            deleteDocumentByQuery(QueryBuilders.boolQuery()
                    .filter(QueryBuilders.termQuery(fessConfig.getIndexFieldConfigId(), dataConfig.getConfigId()))
                    .filter(QueryBuilders.termQuery(fessConfig.getIndexFieldUrl(), url)));
        } catch (final Exception e) {
            logger.warn("Failed to delete the document of {}.", url, e);
        }
    }

    /**
     * Deletes every indexed document matching the query. Separated so that tests can capture it.
     *
     * @param queryBuilder the query
     * @return the number of deleted documents
     */
    protected long deleteDocumentByQuery(final QueryBuilder queryBuilder) {
        return ComponentUtil.getIndexingHelper().deleteDocumentByQuery(ComponentUtil.getSearchEngineClient(), queryBuilder);
    }

    /**
     * Gets the view URL for a JIRA issue.
     *
     * @param issue  the JIRA issue
     * @param client the JIRA client
     * @return the issue view URL
     */
    protected String getIssueViewUrl(final Issue issue, final JiraClient client) {
        return client.getEndpointStrategy().getIssueViewUrl(issue.getKey());
    }

    /**
     * Gets all comments for a JIRA issue as concatenated text.
     *
     * @param issue  the JIRA issue
     * @param client the JIRA client
     * @return the concatenated comments text
     */
    protected String getIssueComments(final Issue issue, final JiraClient client) {
        final StringBuilder sb = new StringBuilder();
        final String id = issue.getId();

        client.getComments(id, comment -> {
            sb.append("\n\n");
            sb.append(getCommentBodyText(comment));
        });

        return sb.toString();
    }

    /**
     * Gets the last modified date of a JIRA issue.
     *
     * @param issue the JIRA issue
     * @return the last modified date, or null if parsing fails
     */
    protected Date getIssueLastModified(final Issue issue) {
        final String updated = issue.getFields().getUpdated();
        try {
            final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSX");
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            return format.parse(updated);
        } catch (final ParseException e) {
            logger.warn("Failed to parse: {}", updated, e);
        }
        return null;
    }

    /**
     * Gets the description of a JIRA issue as text.
     *
     * @param issue the JIRA issue
     * @return the description text
     */
    protected String getIssueDescription(final Issue issue) {
        final Object description = issue.getFields().getDescription();
        if (description instanceof String) {
            return (String) description;
        } else if (description instanceof Map) {
            @SuppressWarnings("unchecked")
            final Map<String, Object> adf = (Map<String, Object>) description;
            return getExtractedTextFromAdf(adf);
        }
        return StringUtil.EMPTY;
    }

    /** ADF node types that end a block and therefore need a separator after them. */
    private static final Set<String> ADF_BLOCK_TYPES =
            Set.of("paragraph", "heading", "tableCell", "tableHeader", "listItem", "codeBlock", "blockquote", "panel");

    /**
     * Extracts text content from Atlassian Document Format (ADF) map.
     *
     * @param adf the ADF map
     * @return the extracted text
     */
    protected String getExtractedTextFromAdf(final Map<String, Object> adf) {
        final StringBuilder sb = new StringBuilder();
        extractTextFromAdf(adf, sb);
        return sb.toString().trim();
    }

    /**
     * Recursively extracts text from ADF objects.
     *
     * @param obj the ADF object (Map or List)
     * @param sb  the StringBuilder to append text to
     */
    @SuppressWarnings("unchecked")
    protected void extractTextFromAdf(final Object obj, final StringBuilder sb) {
        if (obj instanceof Map) {
            final Map<String, Object> map = (Map<String, Object>) obj;
            if (map.containsKey("text")) {
                final Object text = map.get("text");
                if (text != null) {
                    sb.append(text.toString());
                }
            }
            if (map.containsKey("attrs")) {
                final Object attrs = map.get("attrs");
                if (attrs instanceof Map) {
                    final Map<String, Object> attrMap = (Map<String, Object>) attrs;
                    final Object inlineText = "mention".equals(map.get("type")) ? attrMap.get("text")
                            : "inlineCard".equals(map.get("type")) ? attrMap.get("url") : null;
                    if (inlineText != null) {
                        sb.append(' ').append(inlineText).append(' ');
                    }
                }
            }
            if (map.containsKey("content")) {
                extractTextFromAdf(map.get("content"), sb);
            }

            final Object type = map.get("type");
            if (ADF_BLOCK_TYPES.contains(type)) {
                sb.append('\n');
            }
        } else if (obj instanceof List) {
            final List<Object> list = (List<Object>) obj;
            for (final Object item : list) {
                extractTextFromAdf(item, sb);
            }
        }
    }

    /**
     * Gets the body text of a comment.
     *
     * @param comment the comment
     * @return the body text
     */
    protected String getCommentBodyText(final Comment comment) {
        final Object body = comment.getBody();
        if (body instanceof String) {
            return getExtractedTextFromHtml((String) body);
        } else if (body instanceof Map) {
            @SuppressWarnings("unchecked")
            final Map<String, Object> adf = (Map<String, Object>) body;
            return getExtractedTextFromAdf(adf);
        }
        return StringUtil.EMPTY;
    }

}
