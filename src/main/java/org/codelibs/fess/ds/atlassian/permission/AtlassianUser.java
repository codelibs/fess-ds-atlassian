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
package org.codelibs.fess.ds.atlassian.permission;

import java.util.Objects;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A user named by an Atlassian permission. Two users are the same when their ids are.
 *
 * @param id the account id on Cloud, the username on Data Center
 * @param email the email address, or null when it is not known
 * @param active false for a deactivated user
 */
public record AtlassianUser(String id, String email, boolean active) {

    /**
     * Reads a user object of the REST API.
     *
     * @param node the user object
     * @param cloud whether the object is of Atlassian Cloud
     * @return the user, or null when the object names none
     */
    public static AtlassianUser of(final JsonNode node, final boolean cloud) {
        final String id = node.path(cloud ? "accountId" : "name").asText("");
        if (id.isEmpty()) {
            return null;
        }
        final String email = node.path("emailAddress").asText("");
        return new AtlassianUser(id, email.isEmpty() ? null : email, node.path("active").asBoolean(true));
    }

    @Override
    public boolean equals(final Object obj) {
        return obj instanceof final AtlassianUser user && id.equals(user.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}
