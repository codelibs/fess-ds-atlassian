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

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Those one permission layer, such as a project or a space, lets read.
 */
public class Principals {

    private final Set<AtlassianUser> users = new LinkedHashSet<>();

    private final Set<AtlassianGroup> groups = new LinkedHashSet<>();

    private boolean anyone;

    /** Creates an empty layer, which lets nobody read. */
    public Principals() {
    }

    /**
     * Creates a copy of a layer.
     *
     * @param source the layer to copy
     */
    public Principals(final Principals source) {
        users.addAll(source.users);
        groups.addAll(source.groups);
        anyone = source.anyone;
    }

    /**
     * Adds a user.
     *
     * @param user the user, ignored when null
     */
    public void addUser(final AtlassianUser user) {
        if (user != null) {
            users.add(user);
        }
    }

    /**
     * Adds a group.
     *
     * @param group the group
     */
    public void addGroup(final AtlassianGroup group) {
        groups.add(group);
    }

    /** Lets everyone read, including anonymous users. */
    public void addAnyone() {
        anyone = true;
    }

    /**
     * Returns the users.
     *
     * @return the users
     */
    public Set<AtlassianUser> getUsers() {
        return users;
    }

    /**
     * Returns the groups.
     *
     * @return the groups
     */
    public Set<AtlassianGroup> getGroups() {
        return groups;
    }

    /**
     * Returns whether everyone may read.
     *
     * @return true when everyone may read
     */
    public boolean isAnyone() {
        return anyone;
    }
}
