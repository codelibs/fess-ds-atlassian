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

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Represents the fields of a JIRA issue.
 * Contains essential information like summary, description, update time, and
 * comments.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class Fields {

    /** The summary of the issue. */
    protected String summary;

    /** The last updated timestamp of the issue. */
    protected String updated;

    /** The description of the issue. */
    protected Object description;

    /** The comments associated with the issue. */
    protected Comments comment;

    /** The security level of the issue. */
    protected Map<String, Object> security;

    /** The project of the issue. */
    protected Map<String, Object> project;

    /** The user who reported the issue. */
    protected Map<String, Object> reporter;

    /** The user the issue is assigned to. */
    protected Map<String, Object> assignee;

    /**
     * Default constructor.
     */
    public Fields() {
    }

    /**
     * Gets the issue summary.
     *
     * @return the issue summary
     */
    public String getSummary() {
        return summary;
    }

    /**
     * Gets the last updated timestamp.
     *
     * @return the last updated timestamp
     */
    public String getUpdated() {
        return updated;
    }

    /**
     * Gets the issue description.
     *
     * @return the issue description
     */
    public Object getDescription() {
        return description;
    }

    /**
     * Gets the issue comments.
     *
     * @return the issue comments
     */
    public Comments getComment() {
        return comment;
    }

    /**
     * Gets the security level of the issue.
     *
     * @return the security level, or null
     */
    public Map<String, Object> getSecurity() {
        return security;
    }

    /**
     * Gets the project of the issue.
     *
     * @return the project, or null
     */
    public Map<String, Object> getProject() {
        return project;
    }

    /**
     * Gets the reporter of the issue.
     *
     * @return the reporter, or null
     */
    public Map<String, Object> getReporter() {
        return reporter;
    }

    /**
     * Gets the assignee of the issue.
     *
     * @return the assignee, or null
     */
    public Map<String, Object> getAssignee() {
        return assignee;
    }

    @Override
    public String toString() {
        return "Fields [summary=" + summary + ", updated=" + updated + ", description=" + description + "]";
    }

}
