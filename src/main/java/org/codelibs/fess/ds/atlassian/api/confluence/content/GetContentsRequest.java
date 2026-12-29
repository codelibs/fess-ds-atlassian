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
package org.codelibs.fess.ds.atlassian.api.confluence.content;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import org.codelibs.core.lang.StringUtil;
import org.codelibs.curl.CurlException;
import org.codelibs.curl.CurlResponse;
import org.codelibs.fess.ds.atlassian.AtlassianDataStoreException;
import org.codelibs.fess.ds.atlassian.api.AtlassianRequest;
import org.codelibs.fess.ds.atlassian.api.Deployment;
import org.codelibs.fess.ds.atlassian.api.confluence.domain.Content;

/**
 * Request for retrieving Confluence content using the REST API.
 * Supports filtering by type, space, title, status, and pagination.
 */
public class GetContentsRequest extends AtlassianRequest {

    /** The content type filter (e.g., page, blogpost). */
    private String type;

    /** The space key filter. */
    private String spaceKey;

    /** The title filter. */
    private String title;

    /** The status filter. */
    private String status;

    /** The posting day filter. */
    private String postingDay;

    /** The expand parameters for additional data. */
    private String[] expand;

    /** The start index for pagination. */
    private Integer start;

    /** The limit for pagination. */
    private Integer limit;

    /** The continuation cursor for the next page. */
    private String cursor;

    /**
     * Default constructor.
     */
    public GetContentsRequest() {
    }

    /**
     * Sets the content type filter.
     *
     * @param type the content type
     * @return this request instance for method chaining
     */
    public GetContentsRequest type(final String type) {
        this.type = type;
        return this;
    }

    /**
     * Sets the space key filter.
     *
     * @param spaceKey the space key
     * @return this request instance for method chaining
     */
    public GetContentsRequest spaceKey(final String spaceKey) {
        this.spaceKey = spaceKey;
        return this;
    }

    /**
     * Sets the title filter.
     *
     * @param title the title
     * @return this request instance for method chaining
     */
    public GetContentsRequest title(final String title) {
        this.title = title;
        return this;
    }

    /**
     * Sets the status filter.
     *
     * @param status the status
     * @return this request instance for method chaining
     */
    public GetContentsRequest status(final String status) {
        this.status = status;
        return this;
    }

    /**
     * Sets the posting day filter.
     *
     * @param postingDay the posting day
     * @return this request instance for method chaining
     */
    public GetContentsRequest postingDay(final String postingDay) {
        this.postingDay = postingDay;
        return this;
    }

    /**
     * Sets the expand parameters for additional data.
     *
     * @param expand the expand parameters
     * @return this request instance for method chaining
     */
    public GetContentsRequest expand(final String... expand) {
        this.expand = expand;
        return this;
    }

    /**
     * Sets the start index for pagination.
     *
     * @param start the start index
     * @return this request instance for method chaining
     */
    public GetContentsRequest start(final int start) {
        this.start = start;
        return this;
    }

    /**
     * Sets the limit for pagination.
     *
     * @param limit the limit
     * @return this request instance for method chaining
     */
    public GetContentsRequest limit(final int limit) {
        this.limit = limit;
        return this;
    }

    /**
     * Sets the continuation cursor for the next page.
     *
     * @param cursor the cursor
     * @return this request instance for method chaining
     */
    public GetContentsRequest cursor(final String cursor) {
        this.cursor = cursor;
        return this;
    }

    /**
     * Executes the request and returns the response.
     *
     * @return the response containing content list
     */
    public GetContentsResponse execute() {
        try (CurlResponse response = getCurlResponse(GET)) {
            if (response.getHttpStatusCode() != 200) {
                throw new CurlException("HTTP Status : " + response.getHttpStatusCode() + ", error : " + response.getContentAsString());
            }
            return parseResponse(response.getContentAsString());
        } catch (final Exception e) {
            throw new AtlassianDataStoreException("Failed to access " + this, e);
        }
    }

    /**
     * Parses the JSON response into a GetContentsResponse object.
     *
     * @param json the JSON response string
     * @return the parsed response
     */
    public static GetContentsResponse parseResponse(final String json) {
        if (StringUtil.isBlank(json)) {
            final GetContentsResponse response = new GetContentsResponse(Collections.emptyList());
            response.setCutShort(true);
            return response;
        }
        try {
            final JsonNode rootNode = mapper.readTree(json);
            final JsonNode resultsNode = rootNode.get("results");
            final List<Content> contents = new ArrayList<>();

            if (resultsNode != null && resultsNode.isArray()) {
                final Iterator<JsonNode> elements = resultsNode.elements();
                while (elements.hasNext()) {
                    final JsonNode item = elements.next();
                    if (item.has("content")) {
                        final JsonNode contentNode = item.get("content");
                        contents.add(mapper.treeToValue(contentNode, Content.class));
                    } else {
                        contents.add(mapper.treeToValue(item, Content.class));
                    }
                }
            }

            final JsonNode linksNode = rootNode.get("_links");
            final String nextCursor =
                    linksNode != null && linksNode.hasNonNull("next") ? extractCursor(linksNode.get("next").asText()) : null;
            final GetContentsResponse response = new GetContentsResponse(contents, nextCursor, extractStart(rootNode));
            response.setCutShort(resultsNode == null || !resultsNode.isArray()
                    || nextCursor == null && linksNode != null && linksNode.hasNonNull("next"));
            return response;
        } catch (final IOException e) {
            throw new AtlassianDataStoreException("Failed to parse contents from: " + json, e);
        }
    }

    /**
     * Extracts the {@code cursor} query parameter from a {@code _links.next} value.
     *
     * @param nextLink the raw next link, may be null
     * @return the cursor, or null when the link has no cursor parameter
     */
    public static String extractCursor(final String nextLink) {
        if (StringUtil.isBlank(nextLink)) {
            return null;
        }
        final int queryStart = nextLink.indexOf('?');
        if (queryStart < 0) {
            return null;
        }
        for (final String pair : nextLink.substring(queryStart + 1).split("&")) {
            final int eq = pair.indexOf('=');
            if (eq > 0 && "cursor".equals(pair.substring(0, eq))) {
                return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    /**
     * Extracts the {@code start} offset the endpoint reports having served.
     *
     * <p>Comparing it against the offset that was requested is the only way to notice a server
     * that ignores {@code start} and keeps replying with the same full page.</p>
     *
     * @param rootNode the parsed response body
     * @return the served offset, or null when the response does not report one
     */
    public static Integer extractStart(final JsonNode rootNode) {
        final JsonNode startNode = rootNode == null ? null : rootNode.get("start");
        return startNode != null && startNode.isNumber() ? Integer.valueOf(startNode.asInt()) : null;
    }

    @Override
    public String getURL() {
        return apiUrl + "/rest/api/search";
    }

    @Override
    public Map<String, String> getQueryParamMap() {
        final Map<String, String> queryParams = new HashMap<>();

        final List<String> cqlParts = new ArrayList<>();

        if (StringUtil.isNotBlank(type)) {
            cqlParts.add("type=\"" + escapeQuery(type) + "\"");
        }
        if (StringUtil.isNotBlank(spaceKey)) {
            cqlParts.add("space=\"" + escapeQuery(spaceKey) + "\"");
        }
        if (StringUtil.isNotBlank(title)) {
            cqlParts.add("title~\"" + escapeQuery(title) + "\"");
        }
        if (StringUtil.isNotBlank(status)) {
            cqlParts.add("status=\"" + escapeQuery(status) + "\"");
        }
        if (StringUtil.isNotBlank(postingDay)) {
            cqlParts.add("created=\"" + escapeQuery(postingDay) + "\"");
        }

        if (cqlParts.isEmpty()) {
            cqlParts.add("type in (page,blogpost)");
        }

        queryParams.put("cql", String.join(" AND ", cqlParts));

        if (expand != null) {
            queryParams.put("expand", String.join(",", expand));
        }
        if (endpointStrategy.getDeployment() == Deployment.CLOUD) {
            if (cursor != null) {
                queryParams.put("cursor", cursor);
            }
        } else if (start != null) {
            queryParams.put("start", start.toString());
        }
        if (limit != null) {
            queryParams.put("limit", limit.toString());
        }
        return queryParams;
    }

    private String escapeQuery(final String value) {
        return value.replace("\"", "\\\"");
    }

    @Override
    public String toString() {
        return "GetContentsRequest [url=" + getURL() + ", cql=" + getQueryParamMap().get("cql") + ", start=" + start + ", limit=" + limit
                + ", cursor=" + cursor + "]";
    }
}
