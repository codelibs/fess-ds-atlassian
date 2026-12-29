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
package org.codelibs.fess.ds.atlassian.api.jira.domain;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Represents a comment on a JIRA issue.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class Comment {

    /** The body content of the comment. */
    protected Object body;

    /** The group or role the comment is restricted to. */
    protected Map<String, Object> visibility;

    /** Whether the comment is visible to the customers of a service project. */
    protected Boolean jsdPublic;

    /** The entity properties of the comment. */
    protected List<Map<String, Object>> properties;

    /**
     * Default constructor for Comment.
     */
    public Comment() {
        // Default constructor
    }

    /**
     * Gets the comment body.
     *
     * @return the comment body
     */
    public Object getBody() {
        return body;
    }

    /**
     * Gets the visibility restriction.
     *
     * @return the visibility restriction, or null
     */
    public Map<String, Object> getVisibility() {
        return visibility;
    }

    /**
     * Gets the service project visibility.
     *
     * @return the service project visibility, or null
     */
    public Boolean getJsdPublic() {
        return jsdPublic;
    }

    /**
     * Gets the entity properties.
     *
     * @return the entity properties, or null
     */
    public List<Map<String, Object>> getProperties() {
        return properties;
    }

}
