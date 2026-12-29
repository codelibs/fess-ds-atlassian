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
package org.codelibs.fess.ds.atlassian;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.codelibs.fess.ds.atlassian.api.JsonRequest;
import org.codelibs.fess.ds.atlassian.api.confluence.ConfluenceClient;
import org.codelibs.fess.ds.atlassian.api.confluence.content.GetContentsRequest;
import org.codelibs.fess.ds.atlassian.api.confluence.domain.Content;
import org.codelibs.fess.ds.atlassian.api.paging.ListingCutShortException;
import org.codelibs.fess.ds.atlassian.permission.AtlassianGroup;
import org.codelibs.fess.ds.atlassian.permission.AtlassianUser;
import org.codelibs.fess.ds.atlassian.permission.GroupMemberCache;
import org.codelibs.fess.ds.atlassian.permission.LayerIntersection;
import org.codelibs.fess.ds.atlassian.permission.Memo;
import org.codelibs.fess.ds.atlassian.permission.Principals;
import org.codelibs.fess.ds.atlassian.permission.RoleMapper;
import org.codelibs.fess.ds.atlassian.permission.UserName;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Who may read the pages and blog posts of a Confluence Cloud site during one crawl: those who may view
 * the space, narrowed by the view restrictions of the content and of everything above it.
 */
class ConfluencePermissions {

    private static final Logger logger = LogManager.getLogger(ConfluencePermissions.class);

    private static final String PAGE_SIZE = "250";

    private static final String MEMBER_PAGE_SIZE = "200";

    /** The ancestor types whose restrictions can be read. */
    private static final Set<String> READABLE_TYPES = Set.of("page", "folder", "whiteboard", "database");

    /** A page, folder, whiteboard, database or blog post. */
    private record Node(String type, String id) {

        String path() {
            return "/api/v2/" + type + "s/" + id;
        }
    }

    /** The view restriction of a content, which is null when it has none. */
    private record Restriction(Principals principals) {
    }

    private final ConfluenceClient client;

    private final List<String> defaultRoles;

    private final List<String> configRoles;

    private final int maxPermissions;

    private final RoleMapper roleMapper;

    private final Memo<String, Principals> spaces = new Memo<>();

    private final Memo<Node, Restriction> restrictions = new Memo<>();

    private final Memo<Node, List<Node>> ancestors = new Memo<>();

    private final Memo<String, String> groupNames = new Memo<>();

    private final Memo<String, AtlassianUser> users = new Memo<>();

    private final GroupMemberCache groupMembers = new GroupMemberCache(this::loadMembers);

    ConfluencePermissions(final ConfluenceClient client, final UserName userName, final List<String> defaultRoles,
            final List<String> configRoles, final int maxPermissions) {
        this.client = client;
        this.defaultRoles = defaultRoles;
        this.configRoles = configRoles;
        this.maxPermissions = maxPermissions;
        this.roleMapper = new RoleMapper(userName, user -> findUser(user.id()));
    }

    /**
     * Reads one of everything the permissions depend on, so that a crawl which may not read them fails
     * before anything is stored.
     */
    void preflight() {
        try {
            for (final JsonNode space : client.getJson("/api/v2/spaces", Map.of("limit", "1")).path("results")) {
                client.getJson("/api/v2/spaces/" + space.path("id").asText() + "/permissions", Map.of("limit", "1"));
            }
            for (final JsonNode page : client.getJson("/api/v2/pages", Map.of("limit", "1")).path("results")) {
                final Node node = new Node("page", page.path("id").asText());
                client.getJson(node.path() + "/restriction-state", Map.of());
                client.getJson(node.path() + "/permissions", Map.of("limit", "1"));
                client.getJson(node.path() + "/ancestors", Map.of("limit", "1"));
            }
            client.getJson("/rest/api/group", Map.of("limit", "1"));
        } catch (final AtlassianDataStoreException e) {
            throw new AtlassianDataStoreException("Cannot read the permissions of Confluence, which content.roles needs.", e);
        }
    }

    /**
     * Returns the roles of a content.
     *
     * @param content the page or blog post
     * @return the roles, which are empty when it must not be indexed
     */
    List<String> decide(final Content content) {
        try {
            final List<Principals> layers = readLayers(content);
            Principals principals = layers.get(0);
            for (final Principals layer : layers.subList(1, layers.size())) {
                principals = LayerIntersection.intersect(principals, layer, groupMembers);
            }
            // counted before the users are named, which may take a request for each of them
            if (layers.size() > 1 && principals.getUsers().size() + principals.getGroups().size() > maxPermissions) {
                logger.warn("The content {} has more readers than max_permissions={}.", content.getId(), maxPermissions);
                return defaultRoles;
            }
            final Set<String> roles = new LinkedHashSet<>(roleMapper.toRoles(principals));
            roles.addAll(defaultRoles);
            roles.addAll(configRoles);
            return List.copyOf(roles);
        } catch (final AtlassianDataStoreException e) {
            logger.warn("Cannot read the users who may read the content {}.", content.getId(), e);
            return defaultRoles;
        }
    }

    /** The space and every restriction which applies to the content. */
    private List<Principals> readLayers(final Content content) {
        final String spaceId = content.getSpace() == null ? null : content.getSpace().getId();
        if (spaceId == null) {
            throw new AtlassianDataStoreException("The space of the content is unknown.");
        }
        final List<Principals> layers = new ArrayList<>();
        layers.add(spaces.get(spaceId, () -> loadSpace(spaceId)));
        final Node node = new Node(content.getType(), content.getId());
        final List<Node> nodes = new ArrayList<>();
        // a blog post has no parent
        if ("page".equals(node.type())) {
            nodes.addAll(loadAncestors(node, Set.of(node)));
        } else if (!"blogpost".equals(node.type())) {
            throw new AtlassianDataStoreException("The permissions of a " + node.type() + " cannot be read.");
        }
        nodes.add(node);
        for (final Node each : nodes) {
            final Restriction restriction = restrictions.get(each, () -> loadRestriction(each));
            if (restriction.principals() != null) {
                layers.add(restriction.principals());
            }
        }
        return layers;
    }

    private Principals loadSpace(final String spaceId) {
        final Principals principals = new Principals();
        forEachResult("/api/v2/spaces/" + spaceId + "/permissions", Map.of(), grant -> {
            final JsonNode operation = grant.path("operation");
            if ("read".equals(operation.path("key").asText()) && "space".equals(operation.path("targetType").asText())) {
                // another kind of subject, such as a space role, names nobody
                final JsonNode principal = grant.path("principal");
                addPrincipal(principals, principal.path("type").asText(), principal.path("id").asText());
            }
        });
        return principals;
    }

    /**
     * A principal holds either {@code read} or {@code update}, and the latter includes viewing, so the
     * listed permissions do not tell whether viewing is restricted: the restriction state does.
     */
    private Restriction loadRestriction(final Node node) {
        final String state = client.getJson(node.path() + "/restriction-state", Map.of()).path("state").asText();
        if ("OPEN".equals(state) || "EDIT_RESTRICTED".equals(state)) {
            return new Restriction(null);
        }
        if (!"VIEW_RESTRICTED".equals(state)) {
            throw new AtlassianDataStoreException("Unknown restriction state of " + node + ": " + state);
        }
        final Principals principals = new Principals();
        forEachResult(node.path() + "/permissions", Map.of(), entry -> {
            final String operation = entry.path("operation").asText();
            if ("read".equals(operation) || "update".equals(operation)) {
                final JsonNode principal = entry.path("principal");
                addPrincipal(principals, principal.path("principalType").asText(), principal.path("principalId").asText());
            }
        });
        return new Restriction(principals);
    }

    private void addPrincipal(final Principals principals, final String type, final String id) {
        if (id.isEmpty()) {
            return;
        }
        if ("user".equals(type)) {
            principals.addUser(new AtlassianUser(id, null, true));
        } else if ("group".equals(type)) {
            principals.addGroup(new AtlassianGroup(id, groupNames.get(id, () -> loadGroupName(id))));
        } else {
            logger.debug("Ignored a principal of the type {}.", type);
        }
    }

    /**
     * Returns the ancestors of a content, the highest first. The API returns the nearest ones, so those of
     * the highest of them are asked for until there is none.
     */
    private List<Node> loadAncestors(final Node node, final Set<Node> below) {
        return ancestors.get(node, () -> {
            final List<Node> nearest = new ArrayList<>();
            final Set<Node> seen = new HashSet<>(below);
            forEachResult(node.path() + "/ancestors", Map.of(), result -> {
                final Node ancestor = new Node(result.path("type").asText(), result.path("id").asText());
                if (!READABLE_TYPES.contains(ancestor.type())) {
                    throw new AtlassianDataStoreException("The permissions of the ancestor " + ancestor + " cannot be read.");
                }
                if (!seen.add(ancestor)) {
                    throw new ListingCutShortException("The ancestors of " + node + " do not end.");
                }
                nearest.add(ancestor);
            });
            if (nearest.isEmpty()) {
                return nearest;
            }
            final List<Node> all = new ArrayList<>(loadAncestors(nearest.get(0), seen));
            all.addAll(nearest);
            return all;
        });
    }

    /** Reads every page of a list of the v2 API. */
    private void forEachResult(final String path, final Map<String, String> params, final Consumer<JsonNode> consumer) {
        final Set<String> cursors = new HashSet<>();
        String cursor = null;
        while (true) {
            final Map<String, String> query = new HashMap<>(params);
            query.put("limit", PAGE_SIZE);
            if (cursor != null) {
                query.put("cursor", cursor);
            }
            final JsonNode page = getPage(path, query, "results", cursor == null);
            page.path("results").forEach(consumer);
            final String next = page.path("_links").path("next").asText("");
            if (next.isEmpty()) {
                return;
            }
            cursor = GetContentsRequest.extractCursor(next);
            if (cursor == null || !cursors.add(cursor)) {
                throw new ListingCutShortException("The paging of " + path + " does not advance.");
            }
        }
    }

    private JsonNode getPage(final String path, final Map<String, String> query, final String key, final boolean first) {
        try {
            final JsonNode page = client.getJson(path, query);
            if (!page.path(key).isArray()) {
                throw new AtlassianDataStoreException("No list in the response of " + path);
            }
            return page;
        } catch (final AtlassianDataStoreException e) {
            if (first) {
                throw e;
            }
            throw new ListingCutShortException("The listing of " + path + " was cut short.", e);
        }
    }

    private String loadGroupName(final String groupId) {
        final String name = client.getJson("/rest/api/group/by-id", Map.of("id", groupId)).path("name").asText("");
        if (name.isEmpty()) {
            throw new AtlassianDataStoreException("There is no group " + groupId + ".");
        }
        return name;
    }

    private Set<AtlassianUser> loadMembers(final AtlassianGroup group) {
        final String path = "/rest/api/group/" + group.id() + "/membersByGroupId";
        final Set<AtlassianUser> members = new LinkedHashSet<>();
        int start = 0;
        while (true) {
            final JsonNode values =
                    getPage(path, Map.of("start", Integer.toString(start), "limit", MEMBER_PAGE_SIZE), "results", start == 0)
                            .path("results");
            // the server may return fewer than asked for, so only an empty page ends the list
            if (values.isEmpty()) {
                return members;
            }
            final int size = members.size();
            for (final JsonNode value : values) {
                final AtlassianUser user = toUser(value);
                if (user != null) {
                    members.add(user);
                }
            }
            if (members.size() == size) {
                throw new ListingCutShortException("The paging of " + path + " does not advance.");
            }
            start += values.size();
        }
    }

    private static AtlassianUser toUser(final JsonNode node) {
        final String id = node.path("accountId").asText("");
        if (id.isEmpty()) {
            return null;
        }
        final String email = node.path("email").asText("");
        return new AtlassianUser(id, email.isEmpty() ? null : email, true);
    }

    private AtlassianUser findUser(final String accountId) {
        return users.get(accountId, () -> {
            try {
                return toUser(client.getJson("/rest/api/user", Map.of("accountId", accountId)));
            } catch (final JsonRequest.HttpStatusException e) {
                if (e.getStatus() == 404) {
                    return null;
                }
                throw e;
            }
        });
    }
}
