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

import org.codelibs.fesen.opensearch.index.query.QueryBuilders;
import org.codelibs.fesen.opensearch.index.query.QueryBuilder;
import org.codelibs.fess.opensearch.config.exentity.DataConfig;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.helper.PermissionHelper;
import org.codelibs.fess.exception.DataStoreException;
import org.codelibs.fess.ds.callback.IndexUpdateCallback;
import org.codelibs.fess.ds.atlassian.permission.UserName;
import java.util.Set;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.Arrays;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.codelibs.core.lang.StringUtil;
import org.codelibs.fess.Constants;
import org.codelibs.fess.crawler.exception.CrawlingAccessException;
import org.codelibs.fess.crawler.filter.UrlFilter;
import org.codelibs.fess.ds.AbstractDataStore;
import org.codelibs.fess.entity.DataStoreParams;
import org.codelibs.fess.util.ComponentUtil;

/**
 * Abstract base class for Atlassian data stores providing common functionality
 * for crawling JIRA and Confluence instances.
 */
public abstract class AtlassianDataStore extends AbstractDataStore {

    /**
     * Default constructor for Atlassian data store.
     */
    protected AtlassianDataStore() {
        super();
    }

    private static final Logger logger = LogManager.getLogger(AtlassianDataStore.class);

    /** MIME type constant for HTML content. */
    protected static final String MIMETYPE_HTML = "text/html";

    // parameters
    /** Parameter key for ignoring errors during crawling. */
    protected static final String IGNORE_ERROR = "ignore_error";
    /** Parameter key for URL include patterns. */
    protected static final String INCLUDE_PATTERN = "include_pattern";
    /** Parameter key for URL exclude patterns. */
    protected static final String EXCLUDE_PATTERN = "exclude_pattern";
    /** Parameter key for URL filter configuration. */
    protected static final String URL_FILTER = "url_filter";
    /** Parameter key for number of threads configuration. */
    protected static final String NUMBER_OF_THREADS = "number_of_threads";

    /** Parameter key for what a user of Fess is called. */
    protected static final String USER_NAME = "user_name";

    /** Parameter key for the permissions added to every document. */
    protected static final String DEFAULT_PERMISSIONS = "default_permissions";

    /** Parameter key for the permissions added to the documents which anyone may read. */
    protected static final String PUBLIC_PERMISSIONS = "public_permissions";

    /** Parameter key for the maximum number of users and groups of a document narrowed by more than one permission. */
    protected static final String MAX_PERMISSIONS = "max_permissions";

    private static final String KEEP_EXPIRES_DOCS = "keep_expires_docs";

    /** What every data store takes from its parameters to give documents roles. */
    record RoleSettings(UserName userName, List<String> defaultRoles, List<String> configRoles) {
    }

    /** Name of the text extractor to use for content processing. */
    protected String extractorName = "tikaExtractor";

    /** Thrown from the paging callback, which has no other way to end the listing of a stopped crawl. */
    protected static class CrawlStoppedException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        /** Default constructor. */
        protected CrawlStoppedException() {
        }
    }

    /**
     * Sets the name of the text extractor.
     *
     * @param extractorName the extractor name to set
     */
    public void setExtractorName(final String extractorName) {
        this.extractorName = extractorName;
    }

    /**
     * Creates and configures a URL filter based on the provided parameters.
     *
     * @param paramMap the parameter map containing filter configuration
     * @return configured URL filter
     */
    protected UrlFilter getUrlFilter(final DataStoreParams paramMap) {
        final UrlFilter urlFilter = ComponentUtil.getComponent(UrlFilter.class);
        final String include = paramMap.getAsString(INCLUDE_PATTERN);
        if (StringUtil.isNotBlank(include)) {
            urlFilter.addInclude(include);
        }
        final String exclude = paramMap.getAsString(EXCLUDE_PATTERN);
        if (StringUtil.isNotBlank(exclude)) {
            urlFilter.addExclude(exclude);
        }
        urlFilter.init(paramMap.getAsString(Constants.CRAWLING_INFO_ID));
        if (logger.isDebugEnabled()) {
            logger.debug("urlFilter: {}", urlFilter);
        }
        return urlFilter;
    }

    /**
     * Creates a new fixed thread pool executor.
     *
     * @param nThreads the number of threads in the pool
     * @return the configured executor service
     */
    protected ExecutorService newFixedThreadPool(final int nThreads) {
        if (logger.isDebugEnabled()) {
            logger.debug("Executor Thread Pool: {}", nThreads);
        }
        return new ThreadPoolExecutor(nThreads, nThreads, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<Runnable>(nThreads),
                new ThreadPoolExecutor.CallerRunsPolicy());
    }

    /**
     * Gets the number of threads from the parameter map.
     *
     * @param paramMap the parameter map
     * @return the number of threads, defaults to 1
     */
    protected Integer getNumberOfThreads(final DataStoreParams paramMap) {
        return getIntParam(paramMap, NUMBER_OF_THREADS, 1);
    }

    /**
     * Reads an int parameter, falling back to the default when absent, unparsable, or out of
     * int range, instead of letting a bad value (e.g. {@code number_of_threads=abc}) throw a
     * {@link NumberFormatException} that kills the crawl at startup.
     *
     * @param paramMap the configuration parameters
     * @param key the parameter key
     * @param defaultValue the value used when absent, unparsable or out of range
     * @return the resolved value
     */
    protected int getIntParam(final DataStoreParams paramMap, final String key, final int defaultValue) {
        final String value = paramMap.getAsString(key, StringUtil.EMPTY);
        if (StringUtil.isBlank(value)) {
            return defaultValue;
        }
        try {
            final long longValue = Long.parseLong(value.trim());
            if (longValue < Integer.MIN_VALUE || longValue > Integer.MAX_VALUE) {
                logger.warn("Parameter \"{}\" is out of range: {}. Using {}.", key, longValue, defaultValue);
                return defaultValue;
            }
            return (int) longValue;
        } catch (final NumberFormatException e) {
            logger.warn("Parameter \"{}\" is not a number: \"{}\". Using {}.", key, value, defaultValue);
            return defaultValue;
        }
    }

    /**
     * Checks if errors should be ignored during crawling.
     *
     * @param paramMap the parameter map
     * @return true if errors should be ignored, false otherwise
     */
    protected boolean isIgnoreError(final DataStoreParams paramMap) {
        return Constants.TRUE.equalsIgnoreCase(paramMap.getAsString(IGNORE_ERROR, Constants.TRUE));
    }

    /**
     * Creates a configuration map from the provided parameters.
     *
     * @param paramMap the parameter map
     * @return the configuration map
     */
    protected Map<String, Object> createConfigMap(final DataStoreParams paramMap) {
        final Map<String, Object> configMap = new HashMap<>();
        configMap.put(IGNORE_ERROR, isIgnoreError(paramMap));
        configMap.put(URL_FILTER, getUrlFilter(paramMap));
        return configMap;
    }

    /**
     * Extracts text content from HTML.
     *
     * @param body the HTML content
     * @return the extracted text
     */
    public String getExtractedTextFromHtml(final String body) {
        return getExtractedText(body, MIMETYPE_HTML);
    }

    /**
     * Extracts text content from the given text using the specified MIME type.
     *
     * @param text the content to extract text from
     * @param mimeType the MIME type of the content
     * @return the extracted text
     */
    public String getExtractedText(final String text, final String mimeType) {
        try (final InputStream in = new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))) {
            // Ignore mimeType because the extractor specified by extractorName is always used.
            return ComponentUtil.getExtractorFactory().builder(in, null).extractorName(extractorName).extract().getContent();
        } catch (final Exception e) {
            if (!ComponentUtil.getFessConfig().isCrawlerIgnoreContentException()) {
                throw new CrawlingAccessException(e);
            }
            if (logger.isDebugEnabled()) {
                logger.warn("Could not get a text.", e);
            } else {
                logger.warn("Could not get a text. {}", e.getMessage());
            }
            return StringUtil.EMPTY;
        }
    }

    @Override
    public void store(final DataConfig config, final IndexUpdateCallback callback, final DataStoreParams initParamMap) {
        // Documents which are no longer stored, such as those which dropped out of the listing or may not be read any more,
        // would keep their old roles until they expire, so the sweep removes expired documents as well.
        if (usesRoles(config.getHandlerScriptMap()) && !config.getHandlerParameterMap().containsKey(KEEP_EXPIRES_DOCS)) {
            initParamMap.put(KEEP_EXPIRES_DOCS, Constants.FALSE);
        }
        super.store(config, callback, initParamMap);
    }

    /**
     * Returns the script value which holds the roles. The permissions are read only when a script refers to it.
     *
     * @return the script value
     */
    protected abstract String getRolesValue();

    /**
     * Returns whether a script refers to the roles.
     *
     * @param scriptMap the scripts
     * @return true when the permissions are to be read
     */
    protected boolean usesRoles(final Map<String, String> scriptMap) {
        return scriptMap.values().stream().anyMatch(value -> value != null && value.contains(getRolesValue()));
    }

    RoleSettings createRoleSettings(final DataStoreParams paramMap, final Map<String, Object> defaultDataMap, final boolean cloud,
            final String documents) {
        final List<UserName> accepted = List.of(UserName.EMAIL, cloud ? UserName.ACCOUNT_ID : UserName.USERNAME);
        final String names = cloud ? "email or account_id" : "username or email";
        final String value = paramMap.getAsString(USER_NAME, StringUtil.EMPTY).trim();
        if (value.isEmpty()) {
            throw new DataStoreException(
                    USER_NAME + " is required when a script uses " + getRolesValue() + ": " + names + ", whichever names your Fess users.");
        }
        final UserName userName = accepted.stream()
                .filter(name -> name.name().equalsIgnoreCase(value))
                .findFirst()
                .orElseThrow(() -> new DataStoreException(USER_NAME + " must be " + names + ": " + value));
        final List<String> defaultRoles = toRoles(paramMap, DEFAULT_PERMISSIONS);
        final List<String> configRoles = getConfigRoles(defaultDataMap);
        final Set<String> guestRoles = new LinkedHashSet<>(defaultRoles);
        guestRoles.addAll(configRoles);
        guestRoles.retainAll(ComponentUtil.getFessConfig().getSearchGuestRoleList());
        if (!guestRoles.isEmpty()) {
            logger.warn(
                    "{} holds the guest role(s) {}, so anonymous searches find the {}. Remove {role}guest from the "
                            + "Permissions of the crawl config (and from {}) to restrict the {} to those who may read them.",
                    getRolesValue(), guestRoles, documents, DEFAULT_PERMISSIONS, documents);
        }
        return new RoleSettings(userName, defaultRoles, configRoles);
    }

    @SuppressWarnings("unchecked")
    private static List<String> getConfigRoles(final Map<String, Object> defaultDataMap) {
        return defaultDataMap.get(ComponentUtil.getFessConfig().getIndexFieldRole()) instanceof final List<?> roles ? (List<String>) roles
                : List.of();
    }

    /**
     * Returns the roles of the permissions of a parameter.
     *
     * @param paramMap the parameter map
     * @param name the parameter name
     * @return the encoded permissions
     */
    protected static List<String> toRoles(final DataStoreParams paramMap, final String name) {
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

    /**
     * Returns the URL the script gives a document, which is its view URL unless the script changes it.
     *
     * @param name the script variable of the item
     * @param viewUrlKey the key of the view URL in it
     * @param scriptMap the scripts
     * @param paramMap the parameter map
     * @param viewUrl the view URL
     * @return the URL of the document
     */
    protected String getDocumentUrl(final String name, final String viewUrlKey, final Map<String, String> scriptMap,
            final DataStoreParams paramMap, final String viewUrl) {
        final String template = scriptMap.get(ComponentUtil.getFessConfig().getIndexFieldUrl());
        if (template != null) {
            final Map<String, Object> itemMap = new HashMap<>();
            itemMap.put(viewUrlKey, viewUrl);
            final Map<String, Object> resultMap = new LinkedHashMap<>();
            resultMap.put(name, itemMap);
            if (convertValue(getScriptType(paramMap), template, resultMap) instanceof final String url && StringUtil.isNotBlank(url)) {
                return url;
            }
        }
        return viewUrl;
    }

    /**
     * Drops the document this data configuration indexed for an item which is no longer indexed.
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
}
