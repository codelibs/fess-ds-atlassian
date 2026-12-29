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
package org.codelibs.fess.ds.atlassian.api.confluence;

import java.io.Closeable;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import org.codelibs.fess.ds.atlassian.api.AtlassianClient;
import org.codelibs.fess.ds.atlassian.api.AtlassianProduct;
import org.codelibs.fess.ds.atlassian.api.Deployment;
import org.codelibs.fess.ds.atlassian.api.JsonRequest;
import org.codelibs.fess.ds.atlassian.api.confluence.content.GetContentsRequest;
import org.codelibs.fess.ds.atlassian.api.confluence.content.GetContentsResponse;
import org.codelibs.fess.ds.atlassian.api.confluence.content.child.GetAttachmentsOfContentRequest;
import org.codelibs.fess.ds.atlassian.api.confluence.content.child.GetCommentsOfContentRequest;
import org.codelibs.fess.ds.atlassian.api.confluence.content.child.GetCommentsOfContentResponse;
import org.codelibs.fess.ds.atlassian.api.confluence.domain.Comment;
import org.codelibs.fess.ds.atlassian.api.confluence.domain.Content;
import org.codelibs.fess.ds.atlassian.api.confluence.space.GetSpacesRequest;
import org.codelibs.fess.ds.atlassian.api.paging.ListingCutShortException;
import org.codelibs.fess.ds.atlassian.api.paging.PageCursor;
import org.codelibs.fess.ds.atlassian.api.paging.Paginator;
import org.codelibs.fess.entity.DataStoreParams;
import org.codelibs.fess.opensearch.config.exentity.DataConfig;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Confluence API client for accessing Confluence content, spaces, and comments.
 * Provides high-level methods for interacting with Confluence REST API.
 */
public class ConfluenceClient extends AtlassianClient implements Closeable {

    private static final Logger logger = LogManager.getLogger(ConfluenceClient.class);

    /** Default limit for content requests. */
    protected static final String DEFAULT_CONTENT_LIMIT = "25";

    // parameters for confluence
    /** Parameter key for the search page size. */
    protected static final String CONTENT_LIMIT_PARAM = "confluence.limit";

    /**
     * Deprecated parameter key for the search page size.
     *
     * @deprecated Use {@link #CONTENT_LIMIT_PARAM} instead. Will be removed in 16.0.
     */
    @Deprecated
    protected static final String DEPRECATED_CONTENT_LIMIT_PARAM = "content_limit";

    /** The Confluence instance home URL. */
    protected final String confluenceHome;

    /** The Confluence api URL **/
    protected final String confluenceApiUrl;

    /** The maximum number of content items to retrieve per request. */
    protected final Integer contentLimit;

    private boolean completeListings;

    /**
     * Constructs a new Confluence client with the specified parameters.
     *
     * @param dataConfig the data configuration
     * @param paramMap the configuration parameters
     */
    public ConfluenceClient(final DataConfig dataConfig, final DataStoreParams paramMap) {
        super(dataConfig, paramMap, AtlassianProduct.CONFLUENCE);
        confluenceHome = getHome();
        confluenceApiUrl = getApiUrl();
        contentLimit = getContentLimit(paramMap);
    }

    /** Makes a listing of contents which ends before all of it was read fail, instead of being logged. */
    public void requireCompleteListings() {
        completeListings = true;
    }

    @Override
    public void close() {
        // TODO
    }

    /**
     * Gets the Confluence home URL.
     *
     * @return the Confluence home URL
     */
    public String getConfluenceHome() {
        return confluenceHome;
    }

    /**
     * Gets the search page size from parameters.
     *
     * @param paramMap the parameter map
     * @return the page size
     */
    public Integer getContentLimit(final DataStoreParams paramMap) {
        return Integer
                .valueOf(getParamWithDeprecatedAlias(paramMap, CONTENT_LIMIT_PARAM, DEPRECATED_CONTENT_LIMIT_PARAM, DEFAULT_CONTENT_LIMIT));
    }

    /**
     * Returns the resolved search page size.
     *
     * @return the page size
     */
    public Integer getContentLimit() {
        return contentLimit;
    }

    /**
     * Creates a request to get all spaces.
     *
     * @return a GetSpacesRequest instance
     */
    public GetSpacesRequest spaces() {
        return createRequest(new GetSpacesRequest());
    }

    /**
     * Creates a request to get content.
     *
     * @return a GetContentsRequest instance
     */
    public GetContentsRequest contents() {
        return createRequest(new GetContentsRequest());
    }

    /**
     * Creates a request to get comments of specific content.
     *
     * @param contentId the content ID
     * @return a GetCommentsOfContentRequest instance
     */
    public GetCommentsOfContentRequest commentsOfContent(final String contentId) {
        return createRequest(new GetCommentsOfContentRequest(contentId));
    }

    /**
     * Creates a request to get attachments of specific content.
     *
     * @param contentId the content ID
     * @return a GetAttachmentsOfContentRequest instance
     */
    public GetAttachmentsOfContentRequest attachmentsOfContent(final String contentId) {
        return createRequest(new GetAttachmentsOfContentRequest(contentId));
    }

    /**
     * Gets a JSON resource of the Confluence REST API.
     *
     * @param path the path after the API URL, starting with a slash
     * @param queryParams the query parameters
     * @return the response body
     */
    public JsonNode getJson(final String path, final Map<String, String> queryParams) {
        return createRequest(new JsonRequest(path, queryParams)).execute();
    }

    @Override
    protected String getAppHome() {
        return confluenceHome;
    }

    @Override
    protected String getAppApiUrl() {
        return confluenceApiUrl;
    }

    /** A search result can come back without its content: there is nothing to index or to name. */
    private static <T> Consumer<T> skipNull(final Consumer<T> consumer, final String description) {
        return item -> {
            if (item == null) {
                logger.warn("Skipping a result without content in {}.", description);
                return;
            }
            consumer.accept(item);
        };
    }

    /**
     * Retrieves all content pages using pagination and passes them to the consumer.
     *
     * @param consumer the consumer to process each content item
     */
    public void getContents(final Consumer<Content> consumer) {
        getContents("view", consumer);
    }

    /**
     * Retrieves all content pages with their bodies in a representation.
     *
     * @param representation the body representation, view or storage
     * @param consumer the consumer to process each content item
     */
    public void getContents(final String representation, final Consumer<Content> consumer) {
        final boolean cloud = getEndpointStrategy().getDeployment() == Deployment.CLOUD;
        Paginator.forEach("Confluence contents", cursor -> {
            final GetContentsRequest request =
                    contents().limit(contentLimit).expand("content.space", "content.version", "content.body." + representation);
            if (cloud) {
                if (cursor.token() != null) {
                    request.cursor(cursor.token());
                }
            } else {
                request.start(cursor.offset() == null ? 0 : cursor.offset().intValue());
            }

            final GetContentsResponse response = request.execute();
            final List<Content> contents = response.getContents() == null ? List.of() : response.getContents();

            if (cloud) {
                if (completeListings && response.isCutShort()) {
                    throw new ListingCutShortException("The listing of Confluence contents was cut short.");
                }
                final String next = response.getNextCursor();
                return new Paginator.Page<>(contents, next == null ? PageCursor.done() : PageCursor.token(next));
            }

            final int offset = cursor.offset() == null ? 0 : cursor.offset().intValue();
            if (Paginator.isOffsetIgnored("Confluence contents", request.getURL(), offset, response.getStart())) {
                return new Paginator.Page<>(contents, PageCursor.done());
            }

            final boolean last = contents.size() < contentLimit.intValue();
            return new Paginator.Page<>(contents, last ? PageCursor.done() : PageCursor.offset(offset + contents.size()));
        }, skipNull(consumer, "Confluence contents"), completeListings);
    }

    /**
     * Retrieves all comments for specific content using pagination and passes them to the consumer.
     *
     * @param id the content ID
     * @param consumer the consumer to process each comment
     */
    public void getContentComments(final String id, final Consumer<Comment> consumer) {
        getContentComments(id, "view", consumer);
    }

    /**
     * Retrieves all comments of a content with their bodies in a representation.
     *
     * @param id the content ID
     * @param representation the body representation, view or storage
     * @param consumer the consumer to process each comment
     */
    public void getContentComments(final String id, final String representation, final Consumer<Comment> consumer) {
        final boolean cloud = getEndpointStrategy().getDeployment() == Deployment.CLOUD;
        final String description = "Confluence comments of " + id;
        Paginator.forEach(description, cursor -> {
            final GetCommentsOfContentRequest request = commentsOfContent(id).limit(contentLimit).expand("content.body." + representation);
            if (cloud) {
                if (cursor.token() != null) {
                    request.cursor(cursor.token());
                }
            } else {
                request.start(cursor.offset() == null ? 0 : cursor.offset().intValue());
            }

            final GetCommentsOfContentResponse response = request.execute();
            final List<Comment> comments = response.getComments() == null ? List.of() : response.getComments();

            if (cloud) {
                final String next = response.getNextCursor();
                return new Paginator.Page<>(comments, next == null ? PageCursor.done() : PageCursor.token(next));
            }

            final int offset = cursor.offset() == null ? 0 : cursor.offset().intValue();
            if (Paginator.isOffsetIgnored(description, request.getURL(), offset, response.getStart())) {
                return new Paginator.Page<>(comments, PageCursor.done());
            }

            final boolean last = comments.size() < contentLimit.intValue();
            return new Paginator.Page<>(comments, last ? PageCursor.done() : PageCursor.offset(offset + comments.size()));
        }, skipNull(consumer, description));
    }

}
