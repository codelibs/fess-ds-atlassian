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
package org.codelibs.fess.ds.atlassian.api;

import java.util.Map;

import org.codelibs.curl.CurlResponse;
import org.codelibs.fess.ds.atlassian.AtlassianDataStoreException;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A GET request whose response is read as a JSON tree.
 */
public class JsonRequest extends AtlassianRequest {

    /** A response which is not successful. */
    public static class HttpStatusException extends AtlassianDataStoreException {

        private static final long serialVersionUID = 1L;

        private final int status;

        HttpStatusException(final int status, final String url) {
            super("HTTP Status : " + status + " for " + url);
            this.status = status;
        }

        /**
         * Returns the HTTP status.
         *
         * @return the status code
         */
        public int getStatus() {
            return status;
        }
    }

    private final String path;

    private final Map<String, String> queryParams;

    /**
     * Creates a request.
     *
     * @param path the path after the API URL, starting with a slash
     * @param queryParams the query parameters
     */
    public JsonRequest(final String path, final Map<String, String> queryParams) {
        this.path = path;
        this.queryParams = queryParams;
    }

    /**
     * Executes the request.
     *
     * @return the response body
     * @throws HttpStatusException if the server refuses the request, such as with 403 or 404
     * @throws TransientAccessException if the request may succeed another time
     */
    public JsonNode execute() {
        try (CurlResponse response = getCurlResponse(GET)) {
            final int status = response.getHttpStatusCode();
            if (status == 200) {
                return mapper.readTree(response.getContentAsString());
            }
            // an expired credential or a busy server says nothing about what was asked for
            if (status >= 400 && status < 500 && status != 401 && status != 408 && status != 429) {
                throw new HttpStatusException(status, getURL());
            }
            throw new TransientAccessException("HTTP Status : " + status + " for " + getURL());
        } catch (final HttpStatusException | TransientAccessException e) {
            throw e;
        } catch (final Exception e) {
            // retries given up, a transport failure, or a body which is not JSON
            throw new TransientAccessException("Failed to access " + getURL(), e);
        }
    }

    @Override
    public String getURL() {
        return apiUrl + path;
    }

    @Override
    public Map<String, String> getQueryParamMap() {
        return queryParams;
    }
}
