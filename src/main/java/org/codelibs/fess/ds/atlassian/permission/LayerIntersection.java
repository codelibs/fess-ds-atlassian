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

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Those two layers both let read, such as a project and a security level. The roles of Fess are
 * alternatives, so the layers cannot be given to a document one after the other.
 */
public final class LayerIntersection {

    private LayerIntersection() {
    }

    /**
     * Returns the groups which are in both layers, and the users who are in both once the groups
     * are expanded to their members.
     *
     * @param first a layer
     * @param second the other layer
     * @param members the members of the groups
     * @return those who may read through both layers
     */
    public static Principals intersect(final Principals first, final Principals second, final GroupMemberCache members) {
        if (first.isAnyone()) {
            return new Principals(second);
        }
        if (second.isAnyone()) {
            return new Principals(first);
        }
        final Principals result = new Principals();
        first.getGroups().stream().filter(second.getGroups()::contains).forEach(result::addGroup);
        final Map<AtlassianUser, AtlassianUser> firstUsers = expand(first, members);
        if (firstUsers.isEmpty()) {
            return result;
        }
        expand(second, members).forEach((key, user) -> {
            final AtlassianUser other = firstUsers.get(key);
            if (other != null) {
                result.addUser(merge(other, user));
            }
        });
        return result;
    }

    private static Map<AtlassianUser, AtlassianUser> expand(final Principals layer, final GroupMemberCache members) {
        final Map<AtlassianUser, AtlassianUser> users = new LinkedHashMap<>();
        layer.getUsers().forEach(user -> users.merge(user, user, LayerIntersection::merge));
        layer.getGroups().forEach(group -> members.getMembers(group).forEach(user -> users.merge(user, user, LayerIntersection::merge)));
        return users;
    }

    /** One source may know the email address of a user, or that the user is deactivated, and another not. */
    private static AtlassianUser merge(final AtlassianUser first, final AtlassianUser second) {
        return new AtlassianUser(first.id(), first.email() != null ? first.email() : second.email(), first.active() && second.active());
    }
}
