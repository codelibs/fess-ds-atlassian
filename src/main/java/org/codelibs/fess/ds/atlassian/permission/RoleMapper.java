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
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.codelibs.fess.helper.SystemHelper;
import org.codelibs.fess.util.ComponentUtil;

/**
 * Turns the principals of a permission into the search roles of Fess.
 */
public class RoleMapper {

    private static final Logger logger = LogManager.getLogger(RoleMapper.class);

    private final UserName userName;

    private final UnaryOperator<AtlassianUser> lookup;

    private final Set<String> reported = ConcurrentHashMap.newKeySet();

    /**
     * Creates a mapper.
     *
     * @param userName what a user of Fess is called
     * @param lookup returns a user with its email address, or null when there is no such user
     */
    public RoleMapper(final UserName userName, final UnaryOperator<AtlassianUser> lookup) {
        this.userName = userName;
        this.lookup = lookup;
    }

    /**
     * Returns the roles of the users and groups. A user or group without a usable name is left out.
     *
     * @param principals the principals
     * @return the roles
     */
    public List<String> toRoles(final Principals principals) {
        final SystemHelper systemHelper = ComponentUtil.getSystemHelper();
        final Set<String> roles = new LinkedHashSet<>();
        for (final AtlassianGroup group : principals.getGroups()) {
            add(roles, "group " + group.name(), group.name().contains("\\") ? null : systemHelper.getSearchRoleByGroup(group.name()));
        }
        for (final AtlassianUser user : principals.getUsers()) {
            if (!user.active()) {
                continue;
            }
            final String name = getName(user);
            if (name == null || name.isBlank()) {
                if (reported.add(user.id())) {
                    logger.warn("The user {} has no {} which can be read, so it is left out of the permissions.", user.id(),
                            userName.name().toLowerCase(Locale.ROOT));
                }
                continue;
            }
            // Fess drops everything up to a backslash from such a name, which would name someone else
            add(roles, "user " + user.id(), name.contains("\\") ? null : systemHelper.getSearchRoleByUser(name));
        }
        return List.copyOf(roles);
    }

    private void add(final Set<String> roles, final String principal, final String role) {
        if (role == null || ComponentUtil.getFessConfig().getSearchGuestRoleList().contains(role)) {
            if (reported.add(principal)) {
                logger.warn("The {} has a name which cannot be a role and is left out.", principal);
            }
        } else {
            roles.add(role);
        }
    }

    private String getName(final AtlassianUser user) {
        if (userName != UserName.EMAIL) {
            return user.id();
        }
        if (user.email() != null) {
            return user.email();
        }
        final AtlassianUser found = lookup.apply(user);
        return found == null || !found.active() ? null : found.email();
    }
}
