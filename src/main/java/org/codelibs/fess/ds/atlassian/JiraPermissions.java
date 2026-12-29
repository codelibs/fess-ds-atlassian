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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.codelibs.fess.ds.atlassian.api.Deployment;
import org.codelibs.fess.ds.atlassian.api.JsonRequest;
import org.codelibs.fess.ds.atlassian.api.jira.JiraClient;
import org.codelibs.fess.ds.atlassian.api.jira.domain.Comment;
import org.codelibs.fess.ds.atlassian.api.jira.domain.Fields;
import org.codelibs.fess.ds.atlassian.api.jira.domain.Issue;
import org.codelibs.fess.ds.atlassian.permission.AtlassianGroup;
import org.codelibs.fess.ds.atlassian.permission.AtlassianUser;
import org.codelibs.fess.ds.atlassian.permission.Memo;
import org.codelibs.fess.ds.atlassian.permission.Principals;
import org.codelibs.fess.ds.atlassian.permission.RoleMapper;
import org.codelibs.fess.ds.atlassian.permission.UserName;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Who may read the issues of a Jira site during one crawl: the Browse Projects grants of the
 * permission scheme of each project.
 */
class JiraPermissions {

    private static final Logger logger = LogManager.getLogger(JiraPermissions.class);

    private static final ObjectMapper mapper = new ObjectMapper();

    private static final String BROWSE_PROJECTS = "BROWSE_PROJECTS";

    private static final String SECURED_JQL = "level is not EMPTY";

    private static final String PUBLIC_COMMENT_PROPERTY = "sd.public.comment";

    /**
     * What to do with an issue.
     *
     * @param roles the roles of its document
     * @param skipReason why it is not indexed, or null when it is
     */
    record Decision(List<String> roles, String skipReason) {
    }

    /**
     * A project. The principals are null when they cannot be read.
     */
    private record Project(boolean teamManaged, boolean serviceDesk, Principals principals, boolean reporter, boolean assignee) {
    }

    private final JiraClient client;

    private final boolean cloud;

    private final List<String> defaultRoles;

    private final List<String> publicRoles;

    private final List<String> configRoles;

    private final RoleMapper roleMapper;

    private final Map<String, Set<AtlassianGroup>> applicationRoles = new LinkedHashMap<>();

    private final Set<String> securedIds = new HashSet<>();

    private final Memo<String, Project> projects = new Memo<>();

    private final Memo<String, JsonNode> schemes = new Memo<>();

    private final Memo<String, AtlassianUser> users = new Memo<>();

    JiraPermissions(final JiraClient client, final UserName userName, final List<String> defaultRoles, final List<String> publicRoles,
            final List<String> configRoles) {
        this.client = client;
        this.cloud = client.getEndpointStrategy().getDeployment() == Deployment.CLOUD;
        this.defaultRoles = defaultRoles;
        this.publicRoles = publicRoles;
        this.configRoles = configRoles;
        this.roleMapper = new RoleMapper(userName, user -> findUser("username", user.id()));
    }

    /**
     * Reads what every issue depends on, so that a crawl which may not read permissions fails before
     * anything is stored.
     */
    void preflight() {
        try {
            for (final JsonNode role : client.getJson("/applicationrole", Map.of())) {
                final Set<AtlassianGroup> groups = new LinkedHashSet<>();
                for (final JsonNode group : role.path("groupDetails")) {
                    groups.add(new AtlassianGroup(group.path("groupId").asText(null), group.path("name").asText()));
                }
                for (final JsonNode name : role.path("groups")) {
                    groups.add(new AtlassianGroup(null, name.asText()));
                }
                applicationRoles.put(role.path("key").asText(), groups);
            }
            // the security field of an issue may be hidden, so the secured issues are also searched for
            client.getIssues(SECURED_JQL, new String[] { "id" }, issue -> securedIds.add(issue.getId()));
        } catch (final AtlassianDataStoreException e) {
            throw new AtlassianDataStoreException(
                    "Cannot read the permissions of Jira. issue.roles needs a user with the Administer Jira permission.", e);
        }
        if (!securedIds.isEmpty()) {
            logger.info("{} issues have a security level and are not indexed.", securedIds.size());
        }
    }

    Decision decide(final Issue issue) {
        final Fields fields = issue.getFields();
        if (fields.getSecurity() != null || securedIds.contains(issue.getId())) {
            return new Decision(List.of(), "it has a security level");
        }
        final Project project = getProject(fields);
        if (project == null) {
            logger.warn("The project of {} is unknown.", issue.getKey());
            return new Decision(defaultRoles, null);
        }
        if (project.teamManaged()) {
            return new Decision(List.of(), "its project is team-managed");
        }
        if (project.principals() == null) {
            return new Decision(defaultRoles, null);
        }
        try {
            final Principals principals = new Principals(project.principals());
            if (project.reporter()) {
                principals.addUser(toUser(fields.getReporter()));
            }
            if (project.assignee()) {
                principals.addUser(toUser(fields.getAssignee()));
            }
            final Set<String> roles = new LinkedHashSet<>(roleMapper.toRoles(principals));
            roles.addAll(defaultRoles);
            roles.addAll(configRoles);
            if (principals.isAnyone()) {
                roles.addAll(publicRoles);
            }
            return new Decision(List.copyOf(roles), null);
        } catch (final AtlassianDataStoreException e) {
            logger.warn("Cannot read the users who may read {}.", issue.getKey(), e);
            return new Decision(defaultRoles, null);
        }
    }

    /**
     * Returns whether everyone who may read the issue may read the comment.
     *
     * @param issue the issue
     * @param comment the comment
     * @return false for a restricted or internal comment
     */
    boolean isPublicComment(final Issue issue, final Comment comment) {
        if (comment.getVisibility() != null || Boolean.FALSE.equals(comment.getJsdPublic())) {
            return false;
        }
        if (cloud) {
            return true;
        }
        final Project project = getProject(issue.getFields());
        if (project != null && !project.serviceDesk()) {
            return true;
        }
        // Data Center marks a comment of a service project with a property, and treats an unmarked one as internal
        return comment.getProperties() != null && comment.getProperties()
                .stream()
                .anyMatch(property -> PUBLIC_COMMENT_PROPERTY.equals(property.get("key"))
                        && property.get("value") instanceof final Map<?, ?> value && "false".equals(String.valueOf(value.get("internal"))));
    }

    private Project getProject(final Fields fields) {
        final Object key = fields.getProject() == null ? null : fields.getProject().get("key");
        return key == null ? null : projects.get(key.toString(), () -> loadProject(key.toString()));
    }

    private Project loadProject(final String key) {
        // until the type is known, the comments are treated as those of a service project
        boolean serviceDesk = true;
        try {
            final JsonNode project = client.getJson("/project/" + key, Map.of("expand", "lead"));
            serviceDesk = "service_desk".equals(project.path("projectTypeKey").asText());
            if (cloud && ("next-gen".equals(project.path("style").asText()) || project.path("simplified").asBoolean(false))) {
                logger.info("The project {} is team-managed, whose permissions cannot be read, so its issues are not indexed.", key);
                return new Project(true, serviceDesk, null, false, false);
            }
            final String schemeId = client.getJson("/project/" + key + "/permissionscheme", Map.of()).path("id").asText("");
            if (schemeId.isEmpty()) {
                throw new AtlassianDataStoreException("The project " + key + " has no permission scheme.");
            }
            final JsonNode grants = schemes.get(schemeId,
                    () -> client.getJson("/permissionscheme/" + schemeId + "/permission", cloud ? Map.of() : Map.of("expand", "user"))
                            .path("permissions"));
            if (!grants.isArray()) {
                throw new AtlassianDataStoreException("The permission scheme " + schemeId + " has no grants.");
            }
            final Principals principals = new Principals();
            boolean reporter = false;
            boolean assignee = false;
            for (final JsonNode grant : grants) {
                if (!BROWSE_PROJECTS.equals(grant.path("permission").asText())) {
                    continue;
                }
                final JsonNode holder = grant.path("holder");
                switch (holder.path("type").asText()) {
                case "reporter" -> reporter = true;
                case "assignee" -> assignee = true;
                default -> addHolder(principals, holder, key, project);
                }
            }
            return new Project(false, serviceDesk, principals, reporter, assignee);
        } catch (final AtlassianDataStoreException e) {
            logger.warn("Cannot read the permissions of the project {}.", key, e);
            return new Project(false, serviceDesk, null, false, false);
        }
    }

    /**
     * Adds those a grant names, apart from the holders which depend on the issue. A holder of
     * another type, such as a custom field or a portal customer, names nobody.
     */
    private void addHolder(final Principals principals, final JsonNode holder, final String projectKey, final JsonNode project) {
        final String parameter = holder.path("parameter").asText("");
        switch (holder.path("type").asText()) {
        case "anyone" -> principals.addAnyone();
        case "group" -> principals.addGroup(new AtlassianGroup(cloud ? holder.path("value").asText(null) : null, required(parameter)));
        case "user" -> principals.addUser(toHolderUser(holder));
        case "projectLead" -> principals.addUser(AtlassianUser.of(project.path("lead"), cloud));
        case "projectRole" -> addRoleActors(principals, projectKey, required(parameter));
        case "applicationRole" -> {
            // without a parameter the grant is for any logged in user
            if (parameter.isEmpty()) {
                applicationRoles.values().forEach(groups -> groups.forEach(principals::addGroup));
            } else {
                applicationRoles.getOrDefault(parameter, Set.of()).forEach(principals::addGroup);
            }
        }
        default -> logger.debug("Ignored the permission holder {} of the project {}.", holder.path("type").asText(), projectKey);
        }
    }

    private static String required(final String parameter) {
        if (parameter.isEmpty()) {
            throw new AtlassianDataStoreException("A permission holder has no parameter.");
        }
        return parameter;
    }

    private void addRoleActors(final Principals principals, final String projectKey, final String roleId) {
        final JsonNode actors = client.getJson("/project/" + projectKey + "/role/" + roleId, Map.of()).path("actors");
        if (!actors.isArray()) {
            throw new AtlassianDataStoreException("The project role " + roleId + " of " + projectKey + " has no actor list.");
        }
        for (final JsonNode actor : actors) {
            switch (actor.path("type").asText()) {
            case "atlassian-group-role-actor" -> {
                final JsonNode group = cloud ? actor.path("actorGroup") : actor;
                final String name = group.path("name").asText("");
                if (!name.isEmpty()) {
                    principals.addGroup(new AtlassianGroup(group.path("groupId").asText(null), name));
                }
            }
            case "atlassian-user-role-actor" -> principals
                    .addUser(cloud ? AtlassianUser.of(actor.path("actorUser"), true) : AtlassianUser.of(actor, false));
            default -> logger.debug("Ignored an actor of the project {}.", projectKey);
            }
        }
    }

    private AtlassianUser toHolderUser(final JsonNode holder) {
        final String parameter = required(holder.path("parameter").asText(""));
        if (cloud) {
            return new AtlassianUser(parameter, null, true);
        }
        // the parameter of Data Center is a user key, which is not the username
        final AtlassianUser user = AtlassianUser.of(holder.path("user"), false);
        return user != null ? user : findUser("key", parameter);
    }

    private AtlassianUser toUser(final Map<String, Object> user) {
        return user == null ? null : AtlassianUser.of(mapper.valueToTree(user), cloud);
    }

    private AtlassianUser findUser(final String dataCenterParam, final String value) {
        final String param = cloud ? "accountId" : dataCenterParam;
        return users.get(param + "=" + value, () -> {
            try {
                return AtlassianUser.of(client.getJson("/user", Map.of(param, value)), cloud);
            } catch (final JsonRequest.HttpStatusException e) {
                if (e.getStatus() == 404) {
                    return null;
                }
                throw e;
            }
        });
    }

    /**
     * Returns the comment fields to expand.
     *
     * @return the value of expand, or null
     */
    String getCommentExpand() {
        return cloud ? null : "properties";
    }

    /**
     * Returns the issue fields the permissions are decided by.
     *
     * @param fields the other fields
     * @return all the fields to request
     */
    static String[] withPermissionFields(final String... fields) {
        final List<String> list = new ArrayList<>(List.of(fields));
        list.addAll(List.of("security", "project", "reporter", "assignee"));
        return list.toArray(String[]::new);
    }
}
