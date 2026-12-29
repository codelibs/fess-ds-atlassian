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

import java.util.Set;
import java.util.function.Function;

/**
 * The members of the groups asked for during one crawl, each read once.
 */
public class GroupMemberCache {

    private final Function<AtlassianGroup, Set<AtlassianUser>> loader;

    private final Memo<AtlassianGroup, Set<AtlassianUser>> members = new Memo<>();

    /**
     * Creates a cache.
     *
     * @param loader reads the members of a group, and throws when they cannot be read
     */
    public GroupMemberCache(final Function<AtlassianGroup, Set<AtlassianUser>> loader) {
        this.loader = loader;
    }

    /**
     * Returns the members of a group.
     *
     * @param group the group
     * @return the members
     */
    public Set<AtlassianUser> getMembers(final AtlassianGroup group) {
        return members.get(group, () -> loader.apply(group));
    }
}
